package io.infra.structure.schedule.core

import io.infra.structure.schedule.api.ScheduleHandler
import io.infra.structure.schedule.api.ScheduleJobHandler
import io.infra.structure.schedule.model.BlockStrategy
import io.infra.structure.schedule.model.JobExecutionContext
import io.infra.structure.schedule.model.JobExecutionResult
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ExecutorTaskTrackerTest {

    @ScheduleHandler("fast")
    private class FastHandler : ScheduleJobHandler {
        val invocations = AtomicInteger()
        override fun execute(context: JobExecutionContext): JobExecutionResult {
            invocations.incrementAndGet()
            return JobExecutionResult.success("ok-${context.logId}")
        }
    }

    @ScheduleHandler("stubborn")
    private class StubbornFirstRunHandler(
        private val firstStarted: CountDownLatch,
        private val releaseFirst: CountDownLatch
    ) : ScheduleJobHandler {
        val invocations = AtomicInteger()
        override fun execute(context: JobExecutionContext): JobExecutionResult {
            val count = invocations.incrementAndGet()
            if (count == 1) {
                firstStarted.countDown()
                // 故意忽略中断，模拟不响应 interrupt 的旧任务，验证 COVER_EARLY 超时后的自愈能力
                while (releaseFirst.count > 0) {
                    try {
                        releaseFirst.await(20, TimeUnit.MILLISECONDS)
                    } catch (_: InterruptedException) {
                        // 忽略一次中断以触发 COVER_EARLY 等待超时
                    }
                }
                return JobExecutionResult.success("first-done")
            }
            return JobExecutionResult.success("recovered-${context.logId}")
        }
    }

    @Test
    fun `idle job thread exits automatically and recreates on next trigger`() {
        val handler = FastHandler()
        val tracker = ExecutorTaskTracker(
            handlerRegistry = HandlerRegistry(listOf(handler)),
            idleJobThreadTimeoutMillis = 80L
        )
        val first = tracker.run(context(jobId = 101L, logId = 1L, handler = "fast"))
        assertTrue(first.success)

        // 等待超过空闲超时时间，确认旧线程自动回收
        Thread.sleep(200L)
        assertTrue(tracker.isJobIdle(101L))

        val second = tracker.run(context(jobId = 101L, logId = 2L, handler = "fast"))
        assertTrue(second.success, "空闲线程退出后再次触发应自动重建并执行成功")
        assertTrue(handler.invocations.get() == 2)
    }

    @Test
    fun `coverEarly timeout does not leave stale stopped thread rejecting future triggers`() {
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val handler = StubbornFirstRunHandler(firstStarted, releaseFirst)
        val tracker = ExecutorTaskTracker(
            handlerRegistry = HandlerRegistry(listOf(handler)),
            coverEarlyWaitMillis = 80L,
            idleJobThreadTimeoutMillis = 5_000L
        )
        val pool = Executors.newFixedThreadPool(2)
        try {
            val firstFuture = pool.submit<JobExecutionResult> {
                tracker.run(context(jobId = 202L, logId = 10L, handler = "stubborn", blockStrategy = BlockStrategy.COVER_EARLY))
            }
            assertTrue(firstStarted.await(2, TimeUnit.SECONDS))

            // 覆盖等待 80ms 超时：应拒绝并发而不阻塞
            val coverResult = tracker.run(
                context(jobId = 202L, logId = 11L, handler = "stubborn", blockStrategy = BlockStrategy.COVER_EARLY)
            )
            assertFalse(coverResult.success)

            // 放行旧任务使其自然退出
            releaseFirst.countDown()
            assertTrue(firstFuture.get(2, TimeUnit.SECONDS).success)

            // 紧接着发起新触发：即使旧线程曾被标记 toStop=true，也必须立刻恢复，不能误报队列满
            val recovered = tracker.run(
                context(jobId = 202L, logId = 12L, handler = "stubborn", blockStrategy = BlockStrategy.SERIAL)
            )
            assertTrue(recovered.success, "旧线程退出后后续触发应自动恢复，实际消息: ${recovered.message}")
        } finally {
            releaseFirst.countDown()
            tracker.destroy()
            pool.shutdownNow()
        }
    }

    @Test
    fun `destroy stops idle non-daemon job threads promptly without waiting idle timeout`() {
        val handler = FastHandler()
        val tracker = ExecutorTaskTracker(
            handlerRegistry = HandlerRegistry(listOf(handler)),
            idleJobThreadTimeoutMillis = 60_000L
        )
        assertTrue(tracker.run(context(jobId = 303L, logId = 30L, handler = "fast")).success)
        assertTrue(
            Thread.getAllStackTraces().keys.any { it.name == "infra-schedule-job-303" && it.isAlive },
            "任务完成后空闲 JobThread 应处于存活等待态"
        )

        val startNanos = System.nanoTime()
        tracker.destroy()
        val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)
        assertTrue(elapsedMillis < 1_000L, "destroy 应立即唤醒并退出空闲线程，不应等待 60s，实际: ${elapsedMillis}ms")
        assertFalse(
            Thread.getAllStackTraces().keys.any { it.name == "infra-schedule-job-303" && it.isAlive },
            "destroy 后空闲 JobThread 应已完全退出"
        )
    }

    @Test
    fun `interrupted caller waiting for ticket returns cancelled and preserves interrupt flag`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val handler = StubbornFirstRunHandler(started, release)
        val tracker = ExecutorTaskTracker(
            handlerRegistry = HandlerRegistry(listOf(handler)),
            idleJobThreadTimeoutMillis = 5_000L
        )
        val done = CountDownLatch(1)
        var captured: JobExecutionResult? = null
        var interruptedAfterReturn = false
        val caller = Thread {
            try {
                captured = tracker.run(context(jobId = 404L, logId = 40L, handler = "stubborn"))
                interruptedAfterReturn = Thread.currentThread().isInterrupted
            } finally {
                done.countDown()
            }
        }
        try {
            caller.start()
            assertTrue(started.await(2, TimeUnit.SECONDS))
            caller.interrupt()
            assertTrue(done.await(2, TimeUnit.SECONDS), "调用线程被中断后应立即返回")
            assertTrue(captured?.cancelled == true, "等待票据被中断应返回 cancelled=true，实际: $captured")
            assertTrue(interruptedAfterReturn, "应恢复当前线程的中断标志")
        } finally {
            release.countDown()
            tracker.destroy()
        }
    }

    private fun context(
        jobId: Long,
        logId: Long,
        handler: String,
        blockStrategy: BlockStrategy = BlockStrategy.SERIAL
    ) = JobExecutionContext(
        jobId = jobId,
        jobName = "job-$jobId",
        handler = handler,
        parameters = "",
        triggerTime = System.currentTimeMillis(),
        logId = logId,
        blockStrategy = blockStrategy
    )
}
