package io.infra.structure.schedule.core

import io.infra.structure.schedule.properties.InfraScheduleProperties
import io.infra.structure.schedule.web.ScheduleWebPaths
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.DisposableBean
import org.springframework.beans.factory.InitializingBean
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.web.client.RestClient
import java.net.http.HttpClient
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * 将当前执行器存活状态定时上报给调度中心，并在进程关闭时主动上报离线。
 * 使用独立守护调度线程，避免业务应用的 Spring @Scheduled 单线程阻塞导致执行器误掉线。
 */
class ExecutorHeartbeatReporter(
    private val properties: InfraScheduleProperties
) : InitializingBean, DisposableBean {
    private val logger = LoggerFactory.getLogger(javaClass)
    private val heartbeatScheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "infra-schedule-heartbeat").apply { isDaemon = true }
    }
    private val adminBaseUrl = requireNotNull(properties.executor.adminAddress?.takeIf { it.isNotBlank() }) {
        "执行器必须配置 infra.schedule.executor.admin-address"
    }.removeSuffix("/")
    private val httpClient: HttpClient = HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofMillis(properties.executor.connectTimeoutMillis.coerceAtLeast(1L)))
        .build()
    private val client = RestClient.builder()
        .baseUrl(adminBaseUrl)
        .requestFactory(JdkClientHttpRequestFactory(httpClient).apply {
            setReadTimeout(Duration.ofMillis(minOf(properties.executor.readTimeoutMillis, 5_000L).coerceAtLeast(1L)))
        })
        .build()

    override fun afterPropertiesSet() {
        val intervalMillis = properties.executor.heartbeatIntervalMillis.coerceAtLeast(1_000L)
        heartbeatScheduler.scheduleWithFixedDelay(
            { report() },
            0L,
            intervalMillis,
            TimeUnit.MILLISECONDS
        )
    }

    /** 发送当前执行器分组、展示名称和服务地址；网络失败仅影响本次心跳，不会终止后续周期。 */
    fun report() {
        val token = properties.executor.accessToken?.takeIf { it.isNotBlank() }
        runCatching {
            val request = client.post()
                .uri(ScheduleWebPaths.EXECUTOR_HEARTBEAT)
                .body(
                    ExecutorPresenceReport(
                        executorGroup = properties.executor.group,
                        executorName = properties.executor.name ?: properties.executor.group,
                        address = properties.executor.address
                    )
                )
            if (properties.executor.authEnabled) request.header(SCHEDULE_ACCESS_TOKEN_HEADER, token ?: "")
            request.retrieve().toBodilessEntity()
        }.onFailure { exception ->
            logger.warn("上报执行器心跳失败（{}）: {}", properties.executor.group, exception.message)
        }
    }

    /** 进程关闭时先停止心跳调度再向调度中心上报离线，最后关闭底层连接池。 */
    override fun destroy() {
        heartbeatScheduler.shutdownNow()
        try {
            if (!properties.executor.enabled) return
            val group = properties.executor.group
            val address = properties.executor.address
            val token = properties.executor.accessToken?.takeIf { it.isNotBlank() }
            runCatching {
                val request = client.post()
                    .uri(ScheduleWebPaths.EXECUTOR_OFFLINE)
                    .body(ExecutorOfflineReport(executorGroup = group, address = address))
                if (properties.executor.authEnabled) request.header(SCHEDULE_ACCESS_TOKEN_HEADER, token ?: "")
                request.retrieve().toBodilessEntity()
                logger.info("已向调度中心上报执行器离线: {} ({})", group, address ?: "无地址")
            }.onFailure { exception ->
                logger.warn("上报执行器离线失败（{}）: {}", group, exception.message)
            }
        } finally {
            runCatching { httpClient.shutdownNow() }
        }
    }
}

/** 上报到管理端的最小执行器注册载荷。 */
private data class ExecutorPresenceReport(
    /** 心跳所属的全局唯一执行器分组。 */
    val executorGroup: String,
    /** 仅供管理页面展示的执行器名称。 */
    val executorName: String,
    /** 当前进程可被 Admin 回调的服务地址。 */
    val address: String?
)

/** 执行器主动离线上报载荷。 */
private data class ExecutorOfflineReport(
    /** 要注销的执行器分组。 */
    val executorGroup: String,
    /** 非空时仅注销当前实例地址。 */
    val address: String? = null
)
