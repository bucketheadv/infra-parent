package io.infra.structure.schedule.admin.service

import com.sun.net.httpserver.HttpServer
import io.infra.structure.schedule.admin.core.HttpScheduleCancelClient
import io.infra.structure.schedule.admin.core.HttpScheduleExecutorClientFactory
import io.infra.structure.schedule.core.ExecutorRegistry
import io.infra.structure.schedule.core.ExecutorTaskTracker
import io.infra.structure.schedule.core.HandlerRegistry
import io.infra.structure.schedule.model.ExecutionLogQuery
import io.infra.structure.schedule.model.ExecutionStatus
import io.infra.structure.schedule.model.ExecutorAddressMode
import io.infra.structure.schedule.model.ExecutorHeartbeat
import io.infra.structure.schedule.model.ExecutorStatus
import io.infra.structure.schedule.model.JobExecutionLog
import io.infra.structure.schedule.model.JobStatus
import io.infra.structure.schedule.model.RouteStrategy
import io.infra.structure.schedule.model.ScheduleJob
import io.infra.structure.schedule.model.ScheduleTriggerOutbox
import io.infra.structure.schedule.model.ScheduleType
import io.infra.structure.schedule.model.TriggerOutboxStatus
import io.infra.structure.schedule.repository.ExecutorHeartbeatRepository
import io.infra.structure.schedule.repository.RouteCursorRepository
import io.infra.structure.schedule.repository.RouteNodeStat
import io.infra.structure.schedule.repository.RouteNodeStatRepository
import io.infra.structure.schedule.repository.ScheduleExecutionLogRepository
import io.infra.structure.schedule.repository.ScheduleJobRepository
import io.infra.structure.schedule.repository.ScheduleTriggerOutboxRepository
import io.infra.structure.schedule.repository.StaleRunningLogRef
import io.infra.structure.schedule.web.ScheduleWebPaths
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class ScheduleServiceResilienceTest {

    @Test
    fun `dispatchDueJobs isolates poison cron job by disabling it while continuing healthy jobs`() {
        val now = System.currentTimeMillis()
        val poisonJob = ScheduleJob(
            id = 1L,
            name = "poison-cron",
            executorId = 10L,
            handler = "demo",
            scheduleType = ScheduleType.CRON,
            cron = "0 0 0 31 2 *",
            status = JobStatus.ENABLED,
            nextTriggerAt = now - 1_000L,
            createTime = now - 10_000L,
            updateTime = now - 10_000L
        )
        val healthyJob = ScheduleJob(
            id = 2L,
            name = "healthy-fixed-rate",
            executorId = 10L,
            handler = "demo",
            scheduleType = ScheduleType.FIXED_RATE,
            fixedRateMillis = 5_000L,
            status = JobStatus.ENABLED,
            nextTriggerAt = now - 1_000L,
            createTime = now - 10_000L,
            updateTime = now - 10_000L
        )
        val env = createTestEnv(jobs = listOf(poisonJob, healthyJob))
        try {
            env.service.dispatchDueJobs(pageSize = 10, maxPages = 1)

            assertEquals(listOf(1L), env.jobRepo.disabledIds, "无后续触发时间的毒丸 Cron 应被自动停用")
            assertEquals(JobStatus.DISABLED, env.jobRepo.findById(1L)?.status)
            assertEquals(listOf(2L), env.jobRepo.enqueuedJobIds, "同页的正常任务不应被毒丸任务阻塞")
            assertEquals(1, env.outboxRepo.enqueued.size)
            assertEquals(2L, env.outboxRepo.enqueued.first().jobId)
        } finally {
            env.close()
        }
    }

    @Test
    fun `dispatchTriggerOutbox exhausts poison outbox after max attempts and records failed log`() {
        val now = System.currentTimeMillis()
        val job = ScheduleJob(
            id = 3L,
            name = "no-executor-job",
            executorId = 999L,
            handler = "demo",
            scheduleType = ScheduleType.FIXED_RATE,
            fixedRateMillis = 5_000L,
            status = JobStatus.ENABLED,
            nextTriggerAt = now + 5_000L,
            createTime = now - 10_000L,
            updateTime = now - 10_000L
        )
        val poisonOutbox = ScheduleTriggerOutbox(
            id = 30L,
            jobId = 3L,
            triggerTime = now - 5_000L,
            status = TriggerOutboxStatus.PENDING,
            attemptCount = 2,
            createTime = now - 5_000L,
            updateTime = now - 5_000L
        )
        val env = createTestEnv(
            jobs = listOf(job),
            outboxes = listOf(poisonOutbox),
            outboxMaxAttempts = 3,
            rejectWorker = true
        )
        try {
            env.service.dispatchTriggerOutbox(pageSize = 10, maxPages = 1)

            assertEquals(listOf(30L), env.outboxRepo.exhaustedIds, "达到最大重试次数后应调用 markExhausted 终结死信")
            assertTrue(env.outboxRepo.releasedForRetryIds.isEmpty(), "已耗尽的 Outbox 不得再次 releaseForRetry")
            assertEquals(1, env.logRepo.logs.size, "终止死信前应先落盘 FAILED 审计日志")
            assertEquals(ExecutionStatus.FAILED, env.logRepo.logs.values.first().status)
        } finally {
            env.close()
        }
    }

    @Test
    fun `reapStaleRunningLogs does not kill long running resident log on single transient probe failure`() {
        val now = System.currentTimeMillis()
        val threeDaysAgo = now - 3L * 24 * 3_600 * 1_000
        val residentLog = JobExecutionLog(
            id = 99L,
            jobId = 4L,
            executorId = 10L,
            triggerTime = threeDaysAgo,
            status = ExecutionStatus.RUNNING,
            targetAddress = "http://127.0.0.1:1"
        )
        val env = createTestEnv(
            logs = listOf(residentLog),
            addressAlive = true,
            unreachableLogReapMillis = 500L
        )
        try {
            val reaped = env.service.reapStaleRunningLogs(staleAfterMillis = 60_000L, batchSize = 10)
            assertEquals(0, reaped, "长跑常驻任务偶发单次探活不可达时绝不能按 triggerTime 误判 LOST")
            assertEquals(ExecutionStatus.RUNNING, env.logRepo.findById(99L)?.status)
        } finally {
            env.close()
        }
    }

    @Test
    fun `reapStaleRunningLogs closes unreachable logs after continuous unreachable window`() {
        val now = System.currentTimeMillis()
        val runningLog = JobExecutionLog(
            id = 100L,
            jobId = 5L,
            executorId = 10L,
            triggerTime = now - 120_000L,
            status = ExecutionStatus.RUNNING,
            targetAddress = "http://127.0.0.1:1"
        )
        val cancellingLog = JobExecutionLog(
            id = 101L,
            jobId = 5L,
            executorId = 10L,
            triggerTime = now - 120_000L,
            status = ExecutionStatus.CANCELLING,
            targetAddress = "http://127.0.0.1:1"
        )
        val closedLatch = CountDownLatch(2)
        val env = createTestEnv(
            logs = listOf(runningLog, cancellingLog),
            addressAlive = false,
            unreachableLogReapMillis = 120L,
            onLogClosed = { closedLatch.countDown() }
        )
        try {
            // 首次不可达仅记录起点，不立即收口
            val firstReaped = env.service.reapStaleRunningLogs(staleAfterMillis = 60_000L, batchSize = 10)
            assertEquals(0, firstReaped, "首次不可达尚未达到连续失联窗口，不应提前回收")
            assertEquals(ExecutionStatus.RUNNING, env.logRepo.findById(100L)?.status)
            assertEquals(ExecutionStatus.CANCELLING, env.logRepo.findById(101L)?.status)

            // 连续不可达超过 120ms 后再次探活应自动兜底收口
            Thread.sleep(160L)
            val secondReaped = env.service.reapStaleRunningLogs(staleAfterMillis = 60_000L, batchSize = 10)
            assertEquals(2, secondReaped)
            assertTrue(closedLatch.await(5, TimeUnit.SECONDS), "离线不可达执行器的滞留日志应在连续失联窗口后自动收口")
            assertEquals(ExecutionStatus.LOST, env.logRepo.findById(100L)?.status)
            assertEquals(ExecutionStatus.CANCELLED, env.logRepo.findById(101L)?.status)
        } finally {
            env.close()
        }
    }

    @Test
    fun `destroy during in-flight resident execution releases waiter without cancelling remote job or closing log`() {
        val runArrived = CountDownLatch(1)
        val releaseServer = CountDownLatch(1)
        val cancelCalls = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val serverExecutor = Executors.newVirtualThreadPerTaskExecutor()
        server.executor = serverExecutor
        server.createContext(ScheduleWebPaths.EXECUTOR_RUN) { exchange ->
            runArrived.countDown()
            releaseServer.await(10, TimeUnit.SECONDS)
            runCatching { exchange.close() }
        }
        server.createContext(ScheduleWebPaths.EXECUTOR_CANCEL) { exchange ->
            cancelCalls.incrementAndGet()
            val body = """{"cancelled":true}""".toByteArray(StandardCharsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        val now = System.currentTimeMillis()
        val address = "http://127.0.0.1:${server.address.port}"
        val residentJob = ScheduleJob(
            id = 6L,
            name = "resident-remote",
            executorId = 10L,
            handler = "residentHandler",
            scheduleType = ScheduleType.FIXED_RATE,
            fixedRateMillis = 5_000L,
            status = JobStatus.ENABLED,
            routeStrategy = RouteStrategy.FIRST,
            resident = true,
            timeoutSeconds = 0L,
            nextTriggerAt = now + 5_000L,
            createTime = now - 10_000L,
            updateTime = now - 10_000L
        )
        val outbox = ScheduleTriggerOutbox(
            id = 60L,
            jobId = 6L,
            triggerTime = now,
            status = TriggerOutboxStatus.PENDING,
            createTime = now,
            updateTime = now
        )
        val executorNode = ExecutorHeartbeat(
            id = 10L,
            executorGroup = "default",
            executorName = "remote-exec",
            address = address,
            addressMode = ExecutorAddressMode.MANUAL,
            status = ExecutorStatus.ENABLED,
            lastHeartbeatTime = now
        )
        val workerPool = Executors.newVirtualThreadPerTaskExecutor()
        val env = createTestEnv(
            jobs = listOf(residentJob),
            outboxes = listOf(outbox),
            executors = listOf(executorNode),
            customWorkerExecutor = workerPool
        )
        try {
            env.service.dispatchTriggerOutbox(pageSize = 10, maxPages = 1)
            assertTrue(runArrived.await(2, TimeUnit.SECONDS), "远端执行器应已收到常驻任务 /run 请求")
            val activeLog = env.logRepo.logs.values.single()
            assertEquals(ExecutionStatus.QUEUED, activeLog.status)

            // 模拟 Admin 滚动发布停机：先停 ScheduleService，再停 HttpClient 工厂
            env.service.destroy()
            env.clientFactory.destroy()

            // 等待 worker 线程平稳退出，确认既未发 /cancel，也未把活跃日志改写成终态/取消态
            workerPool.shutdown()
            assertTrue(workerPool.awaitTermination(2, TimeUnit.SECONDS), "停机后工作线程应迅速退出不阻塞")
            assertEquals(0, cancelCalls.get(), "Admin 停机绝不能向远端常驻任务发送 /cancel")
            val logAfterShutdown = env.logRepo.findById(activeLog.id)
            assertEquals(ExecutionStatus.QUEUED, logAfterShutdown?.status, "Admin 停机应保留活跃日志待接管，不能写为 CANCELLED/FAILED")
        } finally {
            releaseServer.countDown()
            workerPool.shutdownNow()
            env.close()
            server.stop(0)
            serverExecutor.shutdownNow()
        }
    }

    private fun createTestEnv(
        jobs: List<ScheduleJob> = emptyList(),
        outboxes: List<ScheduleTriggerOutbox> = emptyList(),
        logs: List<JobExecutionLog> = emptyList(),
        executors: List<ExecutorHeartbeat> = emptyList(),
        addressAlive: Boolean = true,
        outboxMaxAttempts: Int = 10,
        outboxMaxAgeMillis: Long = 3_600_000L,
        unreachableLogReapMillis: Long = 3_600_000L,
        rejectWorker: Boolean = false,
        customWorkerExecutor: ExecutorService? = null,
        onLogClosed: () -> Unit = {}
    ): TestEnv {
        val outboxRepo = FakeOutboxRepository(outboxes)
        val jobRepo = FakeJobRepository(jobs, outboxRepo)
        val logRepo = FakeLogRepository(logs, onLogClosed)
        val heartbeatRepo = FakeHeartbeatRepository(addressAlive, executors)
        val clientFactory = HttpScheduleExecutorClientFactory(
            accessToken = null,
            authenticationEnabled = false,
            connectTimeoutMillis = 500L,
            readTimeoutMillis = 1_000L
        )
        val registry = ExecutorRegistry(
            heartbeatRepository = heartbeatRepo,
            heartbeatTimeoutMillis = 30_000L,
            clientFactory = clientFactory,
            routeStatRepository = FakeRouteNodeStatRepository(),
            routeCursorRepository = FakeRouteCursorRepository()
        )
        val workerExecutor = customWorkerExecutor ?: DirectExecutorService(rejectAll = rejectWorker)
        val attemptExecutor = Executors.newVirtualThreadPerTaskExecutor()
        val leaseExecutor = Executors.newSingleThreadScheduledExecutor()
        val cancelClient = HttpScheduleCancelClient(
            accessToken = null,
            authenticationEnabled = false,
            connectTimeoutMillis = 200L,
            readTimeoutMillis = 200L
        )
        val service = ScheduleService(
            jobRepository = jobRepo,
            logRepository = logRepo,
            triggerOutboxRepository = outboxRepo,
            executorRegistry = registry,
            workerExecutor = workerExecutor,
            attemptExecutor = attemptExecutor,
            taskTracker = ExecutorTaskTracker(HandlerRegistry(emptyList())),
            cancelClient = cancelClient,
            claimLeaseMillis = 30_000L,
            schedulerId = "test-scheduler",
            maxExecutionMillis = 60_000L,
            outboxLeaseExecutor = leaseExecutor,
            outboxMaxAttempts = outboxMaxAttempts,
            outboxMaxAgeMillis = outboxMaxAgeMillis,
            unreachableLogReapMillis = unreachableLogReapMillis
        )
        return TestEnv(service, jobRepo, outboxRepo, logRepo, clientFactory, cancelClient, attemptExecutor, leaseExecutor)
    }

    private class TestEnv(
        val service: ScheduleService,
        val jobRepo: FakeJobRepository,
        val outboxRepo: FakeOutboxRepository,
        val logRepo: FakeLogRepository,
        val clientFactory: HttpScheduleExecutorClientFactory,
        private val cancelClient: HttpScheduleCancelClient,
        private val attemptExecutor: java.util.concurrent.ExecutorService,
        private val leaseExecutor: java.util.concurrent.ScheduledExecutorService
    ) : AutoCloseable {
        override fun close() {
            service.destroy()
            clientFactory.destroy()
            cancelClient.destroy()
            attemptExecutor.shutdownNow()
            leaseExecutor.shutdownNow()
        }
    }

    /** 同步直通执行器，避免单元测试因线程调度时序不稳定；[rejectAll] 为真时模拟并发满载背压拒绝。 */
    private class DirectExecutorService(private val rejectAll: Boolean = false) : AbstractExecutorService() {
        @Volatile
        private var shutdown = false
        override fun shutdown() { shutdown = true }
        override fun shutdownNow(): MutableList<Runnable> { shutdown = true; return mutableListOf() }
        override fun isShutdown(): Boolean = shutdown
        override fun isTerminated(): Boolean = shutdown
        override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = true
        override fun execute(command: Runnable) {
            if (rejectAll) throw java.util.concurrent.RejectedExecutionException("worker saturated")
            command.run()
        }
    }

    private class FakeJobRepository(
        initialJobs: List<ScheduleJob>,
        private val outboxRepo: FakeOutboxRepository
    ) : ScheduleJobRepository {
        private val jobs = ConcurrentHashMap<Long, ScheduleJob>().apply {
            initialJobs.forEach { put(it.id, it) }
        }
        val disabledIds = mutableListOf<Long>()
        val enqueuedJobIds = mutableListOf<Long>()

        override fun save(job: ScheduleJob): ScheduleJob { jobs[job.id] = job; return job }
        override fun updateAndCancelPendingOutbox(id: Long, now: Long, updater: (ScheduleJob) -> ScheduleJob): ScheduleJob =
            updater(jobs.getValue(id)).also { jobs[id] = it }
        override fun updateLocked(id: Long, updater: (ScheduleJob) -> ScheduleJob): ScheduleJob =
            updater(jobs.getValue(id)).also { jobs[id] = it }
        override fun findById(id: Long): ScheduleJob? = jobs[id]
        override fun findAll(): List<ScheduleJob> = jobs.values.toList()
        override fun countByExecutorId(executorId: Long): Long = jobs.values.count { it.executorId == executorId }.toLong()
        override fun delete(id: Long): Boolean = jobs.remove(id) != null
        override fun disableAndCancelPendingOutbox(id: Long, now: Long): Boolean = false
        override fun deleteAndCancelPendingOutbox(id: Long, now: Long): Boolean = false
        override fun claimDueJobs(now: Long, limit: Int, leaseMillis: Long, owner: String): List<ScheduleJob> {
            return jobs.values
                .filter { it.status == JobStatus.ENABLED && (it.nextTriggerAt ?: Long.MAX_VALUE) <= now }
                .sortedBy { it.id }
                .take(limit)
                .map { job ->
                    val claimed = job.copy(claimOwner = owner, claimUntil = now + leaseMillis)
                    jobs[job.id] = claimed
                    claimed
                }
        }
        override fun releaseClaim(id: Long, owner: String) {
            jobs[id]?.let { if (it.claimOwner == owner) jobs[id] = it.copy(claimOwner = null, claimUntil = null) }
        }
        override fun disableIfClaimed(id: Long, owner: String, updateTime: Long): Boolean {
            val current = jobs[id] ?: return false
            if (current.claimOwner != owner) return false
            jobs[id] = current.copy(status = JobStatus.DISABLED, nextTriggerAt = null, claimOwner = null, claimUntil = null, updateTime = updateTime)
            disabledIds += id
            return true
        }
        override fun completeSchedule(id: Long, owner: String, lastTriggerAt: Long, nextTriggerAt: Long, updateTime: Long): Boolean = true
        override fun completeScheduleAndEnqueue(
            id: Long,
            owner: String,
            lastTriggerAt: Long,
            nextTriggerAt: Long,
            outbox: ScheduleTriggerOutbox,
            updateTime: Long
        ): Boolean {
            val current = jobs[id] ?: return false
            if (current.claimOwner != owner) return false
            jobs[id] = current.copy(lastTriggerAt = lastTriggerAt, nextTriggerAt = nextTriggerAt, claimOwner = null, claimUntil = null, updateTime = updateTime)
            outboxRepo.enqueue(outbox)
            enqueuedJobIds += id
            return true
        }
        override fun enqueueManual(outbox: ScheduleTriggerOutbox): Boolean = true
    }

    private class FakeOutboxRepository(initial: List<ScheduleTriggerOutbox>) : ScheduleTriggerOutboxRepository {
        private val store = ConcurrentHashMap<Long, ScheduleTriggerOutbox>().apply {
            initial.forEach { put(it.id, it) }
        }
        private val seq = AtomicLong(1000L)
        val enqueued = mutableListOf<ScheduleTriggerOutbox>()
        val exhaustedIds = mutableListOf<Long>()
        val releasedForRetryIds = mutableListOf<Long>()

        override fun enqueue(outbox: ScheduleTriggerOutbox): ScheduleTriggerOutbox {
            val saved = if (outbox.id == 0L) outbox.copy(id = seq.incrementAndGet()) else outbox
            store[saved.id] = saved
            enqueued += saved
            return saved
        }
        override fun claimPending(now: Long, limit: Int, leaseMillis: Long, owner: String): List<ScheduleTriggerOutbox> {
            return store.values
                .filter { it.status == TriggerOutboxStatus.PENDING && (it.claimUntil ?: Long.MIN_VALUE) <= now }
                .sortedBy { it.id }
                .take(limit)
                .map { item ->
                    val claimed = item.copy(
                        status = TriggerOutboxStatus.PROCESSING,
                        claimOwner = owner,
                        claimToken = "tok-${item.id}",
                        claimUntil = now + leaseMillis,
                        attemptCount = item.attemptCount + 1
                    )
                    store[item.id] = claimed
                    claimed
                }
        }
        override fun markDispatched(id: Long, owner: String, claimToken: String, now: Long): Boolean {
            val current = store[id] ?: return false
            store[id] = current.copy(status = TriggerOutboxStatus.DISPATCHED, updateTime = now)
            return true
        }
        override fun renewClaim(id: Long, owner: String, claimToken: String, claimUntil: Long, now: Long): Boolean = true
        override fun releaseForRetry(id: Long, owner: String, claimToken: String, error: String, retryAt: Long): Boolean {
            val current = store[id] ?: return false
            store[id] = current.copy(status = TriggerOutboxStatus.PENDING, claimUntil = retryAt, lastError = error)
            releasedForRetryIds += id
            return true
        }
        override fun markExhausted(id: Long, owner: String, claimToken: String, error: String, now: Long): Boolean {
            val current = store[id] ?: return false
            store[id] = current.copy(status = TriggerOutboxStatus.CANCELLED, lastError = error, updateTime = now)
            exhaustedIds += id
            return true
        }
        override fun cancelPendingByJobId(jobId: Long, now: Long, includeManual: Boolean): Int = 0
        override fun deleteCompletedBefore(updateTimeBefore: Long, limit: Int): Int = 0
    }

    private class FakeLogRepository(
        initial: List<JobExecutionLog>,
        private val onLogClosed: () -> Unit
    ) : ScheduleExecutionLogRepository {
        val logs = ConcurrentHashMap<Long, JobExecutionLog>().apply {
            initial.forEach { put(it.id, it) }
        }
        private val seq = AtomicLong(500L)

        override fun append(log: JobExecutionLog): JobExecutionLog {
            val saved = if (log.id == 0L) log.copy(id = seq.incrementAndGet()) else log
            logs[saved.id] = saved
            return saved
        }
        override fun appendIfJobEnabled(log: JobExecutionLog, outboxId: Long?, owner: String?, claimToken: String?, now: Long?): JobExecutionLog? =
            append(log)
        override fun findById(id: Long): JobExecutionLog? = logs[id]
        override fun update(log: JobExecutionLog) { logs[log.id] = log }
        override fun delete(id: Long): Boolean = logs.remove(id) != null
        override fun finishIfExecuting(log: JobExecutionLog): Boolean { logs[log.id] = log; return true }
        override fun requestCancellation(log: JobExecutionLog, timeout: Boolean): Boolean {
            val current = logs[log.id] ?: return false
            if (current.status != ExecutionStatus.QUEUED && current.status != ExecutionStatus.RUNNING) return false
            logs[log.id] = current.copy(
                status = if (timeout) ExecutionStatus.TIMING_OUT else ExecutionStatus.CANCELLING,
                message = log.message
            )
            return true
        }
        override fun finishPendingCancellation(
            id: Long,
            pendingStatus: ExecutionStatus,
            finalStatus: ExecutionStatus,
            finishTime: Long,
            durationMillis: Long,
            message: String
        ): Boolean {
            val current = logs[id] ?: return false
            if (current.status != pendingStatus) return false
            logs[id] = current.copy(status = finalStatus, finishTime = finishTime, durationMillis = durationMillis, message = message)
            onLogClosed()
            return true
        }
        override fun finishFromExecutor(log: JobExecutionLog, timeoutMessage: String): Boolean { logs[log.id] = log; return true }
        override fun markRunningIfQueued(logId: Long, message: String): Boolean = true
        override fun appendHandleLog(logId: Long, chunk: String): Boolean = true
        override fun findPendingCancellationCandidates(afterId: Long, limit: Int): List<StaleRunningLogRef> =
            logs.values
                .filter { it.id > afterId && (it.status == ExecutionStatus.CANCELLING || it.status == ExecutionStatus.TIMING_OUT) }
                .sortedBy { it.id }
                .take(limit)
                .map { StaleRunningLogRef(it.id, it.jobId, it.targetAddress, it.status, it.triggerTime) }
        override fun findStaleRunningCandidates(staleBeforeTriggerTime: Long, afterId: Long, limit: Int): List<StaleRunningLogRef> =
            logs.values
                .filter {
                    it.id > afterId &&
                        (it.status == ExecutionStatus.QUEUED || it.status == ExecutionStatus.RUNNING) &&
                        it.triggerTime <= staleBeforeTriggerTime
                }
                .sortedBy { it.id }
                .take(limit)
                .map { StaleRunningLogRef(it.id, it.jobId, it.targetAddress, it.status, it.triggerTime) }
        override fun markLostIfActive(id: Long, now: Long, message: String): Boolean {
            val current = logs[id] ?: return false
            if (current.status != ExecutionStatus.QUEUED && current.status != ExecutionStatus.RUNNING) return false
            logs[id] = current.copy(status = ExecutionStatus.LOST, finishTime = now, message = message)
            onLogClosed()
            return true
        }
        override fun findActiveByJobId(jobId: Long, limit: Int): List<JobExecutionLog> = emptyList()
        override fun findByJobId(jobId: Long, limit: Int): List<JobExecutionLog> = emptyList()
        override fun query(query: ExecutionLogQuery): List<JobExecutionLog> = emptyList()
        override fun count(query: ExecutionLogQuery): Long = 0
        override fun deleteFinishedBefore(finishTimeBefore: Long, limit: Int): Int = 0
    }

    private class FakeHeartbeatRepository(
        private val alive: Boolean,
        executors: List<ExecutorHeartbeat> = emptyList()
    ) : ExecutorHeartbeatRepository {
        private val store = executors.associateBy { it.id }
        override fun heartbeat(heartbeat: ExecutorHeartbeat) {}
        override fun save(executor: ExecutorHeartbeat): ExecutorHeartbeat = executor
        override fun findById(id: Long): ExecutorHeartbeat? = store[id]
        override fun findByGroup(executorGroup: String): ExecutorHeartbeat? =
            store.values.firstOrNull { it.executorGroup == executorGroup }
        override fun list(executorGroup: String, now: Long, timeoutMillis: Long): List<ExecutorHeartbeat> =
            store.values.filter { it.executorGroup == executorGroup }
        override fun listRegistered(executorGroup: String): List<ExecutorHeartbeat> =
            store.values.filter { it.executorGroup == executorGroup }
        override fun listRegistered(): List<ExecutorHeartbeat> = store.values.toList()
        override fun updateStatus(id: Long, status: ExecutorStatus): Boolean = false
        override fun markOffline(executorGroup: String, address: String?): Boolean = false
        override fun listRoutableAddresses(executorId: Long, now: Long, timeoutMillis: Long): List<String> =
            store[executorId]?.address?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() } ?: emptyList()
        override fun isAddressAlive(address: String, now: Long, timeoutMillis: Long): Boolean = alive
        override fun deleteIfUnreferenced(id: Long): Boolean = false
    }

    private class FakeRouteNodeStatRepository : RouteNodeStatRepository {
        override fun stats(nodeKeys: Collection<String>): Map<String, RouteNodeStat> = emptyMap()
        override fun recordUse(nodeKey: String, now: Long) {}
    }

    private class FakeRouteCursorRepository : RouteCursorRepository {
        override fun nextRoundIndex(cursorKey: String, candidateSize: Int): Int = 0
    }
}
