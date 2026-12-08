package io.infra.structure.schedule.admin.core

import com.sun.net.httpserver.HttpServer
import io.infra.structure.schedule.model.ExecutorHeartbeat
import io.infra.structure.schedule.model.JobExecutionContext
import io.infra.structure.schedule.model.JobExecutionResult
import io.infra.structure.schedule.web.ScheduleWebPaths
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class HttpScheduleExecutorTest {

    @Test
    fun `unlimited timeout resident request waits beyond default read timeout and succeeds`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val serverExecutor = Executors.newVirtualThreadPerTaskExecutor()
        server.executor = serverExecutor
        server.createContext(ScheduleWebPaths.EXECUTOR_RUN) { exchange ->
            Thread.sleep(300L)
            val body = """{"success":true,"message":"resident-ok","discarded":false,"cancelled":false,"uncertain":false}"""
                .toByteArray(StandardCharsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        val factory = HttpScheduleExecutorClientFactory(
            accessToken = null,
            authenticationEnabled = false,
            connectTimeoutMillis = 1_000L,
            readTimeoutMillis = 120L
        )
        try {
            val port = server.address.port
            val executor = factory.create(
                ExecutorHeartbeat(
                    id = 1L,
                    executorGroup = "default",
                    executorName = "test-exec-1",
                    address = "http://127.0.0.1:$port",
                    lastHeartbeatTime = System.currentTimeMillis()
                )
            )
            assertNotNull(executor, "工厂应为合法 HTTP 地址创建执行器")
            val result = executor!!.execute(
                JobExecutionContext(
                    jobId = 1L,
                    jobName = "resident-job",
                    handler = "demo",
                    parameters = "",
                    triggerTime = System.currentTimeMillis(),
                    logId = 10L,
                    executionTimeoutMillis = 0L
                )
            )
            assertTrue(result.success, "executionTimeoutMillis=0 的常驻请求不应被默认 120ms 读超时截断，实际: ${result.message}")
            assertEquals("resident-ok", result.message)
        } finally {
            factory.destroy()
            server.stop(0)
            serverExecutor.shutdownNow()
        }
    }

    @Test
    fun `blocking unlimited request responds to Future cancel interrupt promptly`() {
        val requestArrived = CountDownLatch(1)
        val releaseServer = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val serverExecutor = Executors.newVirtualThreadPerTaskExecutor()
        server.executor = serverExecutor
        server.createContext(ScheduleWebPaths.EXECUTOR_RUN) { exchange ->
            requestArrived.countDown()
            releaseServer.await(10, TimeUnit.SECONDS)
            runCatching { exchange.close() }
        }
        server.start()
        val factory = HttpScheduleExecutorClientFactory(
            accessToken = null,
            authenticationEnabled = false,
            connectTimeoutMillis = 1_000L,
            readTimeoutMillis = 5_000L
        )
        val virtualPool = Executors.newVirtualThreadPerTaskExecutor()
        val executedFinished = CountDownLatch(1)
        var capturedResult: JobExecutionResult? = null
        try {
            val port = server.address.port
            val executor = factory.create(
                ExecutorHeartbeat(
                    id = 2L,
                    executorGroup = "default",
                    executorName = "test-exec-2",
                    address = "http://127.0.0.1:$port",
                    lastHeartbeatTime = System.currentTimeMillis()
                )
            )
            assertNotNull(executor, "工厂应为合法 HTTP 地址创建执行器")
            val future = virtualPool.submit<JobExecutionResult> {
                try {
                    executor!!.execute(
                        JobExecutionContext(
                            jobId = 2L,
                            jobName = "hanging-job",
                            handler = "demo",
                            parameters = "",
                            triggerTime = System.currentTimeMillis(),
                            logId = 20L,
                            executionTimeoutMillis = 0L
                        )
                    ).also { capturedResult = it }
                } finally {
                    executedFinished.countDown()
                }
            }
            assertTrue(requestArrived.await(2, TimeUnit.SECONDS), "服务端应收到 HTTP 请求")
            val cancelStartNanos = System.nanoTime()
            future.cancel(true)
            assertTrue(executedFinished.await(1_500, TimeUnit.MILLISECONDS), "原生 HttpClient 阻塞读应在 cancel(true) 后立即中断退出")
            val elapsedMillis = (System.nanoTime() - cancelStartNanos) / 1_000_000
            assertTrue(elapsedMillis < 1_000L, "中断释放耗时应远小于 1s，实际: ${elapsedMillis}ms")
            assertTrue(capturedResult?.cancelled == true, "被中断的请求应返回 cancelled=true，实际: $capturedResult")
        } finally {
            releaseServer.countDown()
            factory.destroy()
            virtualPool.shutdownNow()
            server.stop(0)
            serverExecutor.shutdownNow()
        }
    }

    @Test
    fun `factory destroy aborts blocking unlimited resident request promptly as uncertain`() {
        val requestArrived = CountDownLatch(1)
        val releaseServer = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val serverExecutor = Executors.newVirtualThreadPerTaskExecutor()
        server.executor = serverExecutor
        server.createContext(ScheduleWebPaths.EXECUTOR_RUN) { exchange ->
            requestArrived.countDown()
            releaseServer.await(10, TimeUnit.SECONDS)
            runCatching { exchange.close() }
        }
        server.start()
        val factory = HttpScheduleExecutorClientFactory(
            accessToken = null,
            authenticationEnabled = false,
            connectTimeoutMillis = 1_000L,
            readTimeoutMillis = 5_000L
        )
        val virtualPool = Executors.newVirtualThreadPerTaskExecutor()
        val executedFinished = CountDownLatch(1)
        var capturedResult: JobExecutionResult? = null
        try {
            val port = server.address.port
            val executor = factory.create(
                ExecutorHeartbeat(
                    id = 3L,
                    executorGroup = "default",
                    executorName = "test-exec-3",
                    address = "http://127.0.0.1:$port",
                    lastHeartbeatTime = System.currentTimeMillis()
                )
            )
            assertNotNull(executor)
            virtualPool.submit {
                try {
                    capturedResult = executor!!.execute(
                        JobExecutionContext(
                            jobId = 3L,
                            jobName = "resident-shutdown-job",
                            handler = "demo",
                            parameters = "",
                            triggerTime = System.currentTimeMillis(),
                            logId = 30L,
                            executionTimeoutMillis = 0L
                        )
                    )
                } finally {
                    executedFinished.countDown()
                }
            }
            assertTrue(requestArrived.await(2, TimeUnit.SECONDS), "服务端应收到无限超时常驻请求")
            val destroyStartNanos = System.nanoTime()
            factory.destroy()
            val destroyElapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - destroyStartNanos)
            assertTrue(destroyElapsedMillis < 1_000L, "factory.destroy 不应被在途无限超时请求卡死，实际: ${destroyElapsedMillis}ms")
            assertTrue(executedFinished.await(1_500, TimeUnit.MILLISECONDS), "shutdownNow 后在途请求应立即返回")
            assertTrue(capturedResult?.uncertain == true, "调度中心停机中断的在途请求应标记 uncertain=true，实际: $capturedResult")
            assertFalse(capturedResult?.cancelled == true, "调度中心停机绝不能将远端仍在运行的常驻任务误判为 cancelled")
        } finally {
            releaseServer.countDown()
            virtualPool.shutdownNow()
            server.stop(0)
            serverExecutor.shutdownNow()
        }
    }
}
