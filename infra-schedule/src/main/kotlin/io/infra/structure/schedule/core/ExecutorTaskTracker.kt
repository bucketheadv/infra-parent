package io.infra.structure.schedule.core

import io.infra.structure.schedule.model.BlockStrategy
import io.infra.structure.schedule.model.JobExecutionContext
import io.infra.structure.schedule.model.JobExecutionResult
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.DisposableBean
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 执行器侧任务协调器：按 jobId 维护 JobThread，解释阻塞策略（对齐 xxl-job ExecutorBizImpl.run）。
 * HTTP `/run` 与本地执行器共用。
 */
class ExecutorTaskTracker(
    private val handlerRegistry: HandlerRegistry,
    private val coverEarlyWaitMillis: Long = 5_000L,
    private val idleJobThreadTimeoutMillis: Long = 300_000L,
    private val onExecutionStarted: (JobExecutionContext) -> Unit = {},
    private val onExecutionFinished: (JobExecutionContext, JobExecutionResult, Long) -> Unit = { _, _, _ -> }
) : DisposableBean {
    private val logger = LoggerFactory.getLogger(javaClass)
    private val jobThreads = ConcurrentHashMap<Long, ExecutorJobThread>()
    /**
     * 仅为正在协调的 jobId 保留互斥锁，并通过引用计数延迟回收。
     * 线程退出与新请求交错时不能提前移除锁，否则两个请求可能各自创建一把锁并同时协调同一个 jobId。
     */
    private val admissionLocks = ConcurrentHashMap<Long, AdmissionLock>()

    /**
     * 按阻塞策略入队或丢弃/覆盖，并同步等待本次触发的执行结果。
     */
    fun run(context: JobExecutionContext): JobExecutionResult {
        val jobId = context.jobId
        if (jobId <= 0) {
            return JobExecutionResult.failure("无效的 jobId")
        }
        val admission = admissionLocks.compute(jobId) { _, current ->
            (current ?: AdmissionLock()).also { it.users.incrementAndGet() }
        } ?: error("无法取得任务协调锁: $jobId")
        val ticket = TriggerTicket(context)
        try {
            synchronized(admission.monitor) {
                var jobThread = jobThreads[jobId]
                // 线程已死，或已进入停止态且不再持有活跃 Handler/队列时，立刻替换，避免 toStop=true 残留误拒新触发。
                if (jobThread != null && (!jobThread.isAlive || (jobThread.isStopped() && !jobThread.isRunningOrHasQueue()))) {
                    jobThreads.remove(jobId, jobThread)
                    jobThread = null
                }
                if (jobThread != null && jobThread.isRunningOrHasQueue()) {
                    when (context.blockStrategy) {
                        BlockStrategy.DISCARD_LATER -> {
                            logger.info(
                                "DISCARD_LATER 丢弃触发: jobId={}, logId={}",
                                jobId,
                                context.logId
                            )
                            return JobExecutionResult.discarded("block strategy effect：丢弃后续调度")
                        }
                        BlockStrategy.COVER_EARLY -> {
                            val reason = "block strategy effect：覆盖之前调度"
                            logger.warn(
                                "COVER_EARLY 覆盖前序: jobId={}, logId={}",
                                jobId,
                                context.logId
                            )
                            if (!jobThread.stopForCover(reason, coverEarlyWaitMillis)) {
                                return JobExecutionResult.failure("COVER_EARLY 等待旧任务退出超时，拒绝并发执行")
                            }
                            jobThreads.remove(jobId, jobThread)
                            jobThread = null
                        }
                        BlockStrategy.SERIAL -> {
                            // 入队串行
                        }
                    }
                }
                if (jobThread == null) {
                    jobThread = createAndStartJobThread(jobId, admission)
                }
                if (!jobThread.offer(ticket)) {
                    // 消除空闲退出瞬间（刚置 toStop=true）与新触发交错的极窄竞态：原线程无活跃任务时就地重建并重试一次。
                    if (jobThread.isStopped() && !jobThread.isRunningOrHasQueue()) {
                        jobThreads.remove(jobId, jobThread)
                        jobThread = createAndStartJobThread(jobId, admission)
                        if (!jobThread.offer(ticket)) {
                            return JobExecutionResult.failure("触发队列已满")
                        }
                    } else {
                        val reason = if (jobThread.isStopped()) "旧任务线程正在退出，暂不可入队" else "触发队列已满"
                        return JobExecutionResult.failure(reason)
                    }
                }
            }
        } finally {
            synchronized(admission.monitor) {
                if (admission.users.decrementAndGet() == 0 && !jobThreads.containsKey(jobId)) {
                    admissionLocks.computeIfPresent(jobId) { _, current ->
                        if (current === admission && current.users.get() == 0) null else current
                    }
                }
            }
        }
        return ticket.await()
    }

    private fun createAndStartJobThread(jobId: Long, admission: AdmissionLock): ExecutorJobThread {
        val thread = ExecutorJobThread(
            jobId = jobId,
            handlerRegistry = handlerRegistry,
            idleTimeoutMillis = idleJobThreadTimeoutMillis,
            onExecutionStarted = onExecutionStarted,
            onExecutionFinished = onExecutionFinished
        ) { exited ->
            // COVER_EARLY 会持有 admission monitor 等待旧线程退出；退出回调不能再争用
            // 该 monitor，否则 join 会互相等待。Map.compute 保证回收与新请求取锁原子串行。
            jobThreads.remove(jobId, exited)
            admissionLocks.computeIfPresent(jobId) { _, current ->
                if (current === admission && current.users.get() == 0) null else current
            }
        }
        jobThreads[jobId] = thread
        thread.start()
        return thread
    }

    /** 中断指定日志对应的 handler 或队列项。 */
    fun cancel(logId: Long): Boolean {
        var cancelled = false
        for (thread in jobThreads.values) {
            if (thread.cancel(logId)) cancelled = true
        }
        if (cancelled) {
            logger.warn("已向执行线程发送中止信号: logId={}", logId)
        }
        return cancelled
    }

    /** 指定日志 ID 是否仍在执行或排队。 */
    fun isRunning(logId: Long): Boolean = jobThreads.values.any { it.isRunning(logId) }

    /** 指定 job 是否空闲（无运行中 handler 且队列为空），供 BUSY_OVER idleBeat。 */
    fun isJobIdle(jobId: Long): Boolean {
        val thread = jobThreads[jobId] ?: return true
        if (!thread.isAlive) return true
        return !thread.isRunningOrHasQueue()
    }

    /** 容器关闭时通知所有执行线程停止并做短时有界等待，防止非守护空闲线程拖住 JVM 退出。 */
    override fun destroy() {
        val snapshot = jobThreads.values.toList()
        if (snapshot.isEmpty()) return
        snapshot.forEach { thread ->
            runCatching { thread.requestShutdown("执行器正在关闭，任务已终止") }
        }
        val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(SHUTDOWN_WAIT_MILLIS)
        for (thread in snapshot) {
            val remainingMillis = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime())
            if (remainingMillis <= 0L) break
            try {
                thread.join(remainingMillis)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
        }
    }

    /** 同一 jobId 的入队协调锁与当前等待请求数。 */
    private class AdmissionLock {
        val monitor = Any()
        val users = AtomicInteger()
    }

    private companion object {
        const val SHUTDOWN_WAIT_MILLIS = 2_000L
    }
}
