package io.infra.structure.schedule.admin.autoconfigure

import io.infra.structure.schedule.admin.core.HttpScheduleCancelClient
import io.infra.structure.schedule.admin.core.HttpScheduleExecutorClientFactory
import io.infra.structure.schedule.admin.core.ScheduleDispatcher
import io.infra.structure.schedule.admin.service.ScheduleService
import io.infra.structure.schedule.admin.web.ScheduleAdminAccessInterceptor
import io.infra.structure.schedule.admin.web.ScheduleAdminApiExceptionHandler
import io.infra.structure.schedule.admin.web.ScheduleAdminController
import io.infra.structure.schedule.admin.web.ScheduleAdminWebConfigurer
import io.infra.structure.schedule.autoconfigure.InfraScheduleAutoConfiguration
import io.infra.structure.schedule.core.ExecutorRegistry
import io.infra.structure.schedule.core.ExecutorTaskTracker
import io.infra.structure.schedule.core.ScheduleExecutorClientFactory
import io.infra.structure.schedule.properties.InfraScheduleProperties
import io.infra.structure.schedule.repository.ExecutorHeartbeatRepository
import io.infra.structure.schedule.repository.RouteCursorRepository
import io.infra.structure.schedule.repository.RouteNodeStatRepository
import io.infra.structure.schedule.repository.ScheduleExecutionLogRepository
import io.infra.structure.schedule.repository.ScheduleJobRepository
import io.infra.structure.schedule.repository.ScheduleTriggerOutboxRepository
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.TaskScheduler
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * 调度中心自动配置：任务扫描、管理 REST、远程执行器客户端。
 */
@AutoConfiguration(
    after = [
        InfraScheduleAutoConfiguration::class,
        InfraScheduleAdminPersistenceAutoConfiguration::class
    ]
)
@EnableScheduling
@ConditionalOnProperty(prefix = "infra.schedule", name = ["enabled"], havingValue = "true")
@ConditionalOnProperty(prefix = "infra.schedule.management", name = ["enabled"], havingValue = "true")
class InfraScheduleAdminAutoConfiguration {

    /**
     * 基于虚拟线程的有界并发工作执行器（无内存积压队列）。
     *
     * 长耗时或常驻任务同步等待远程 /run 返回，使用虚拟线程避免区区数个长任务占死固定平台线程池；
     * 达到并发上限时立刻拒绝并退回 Outbox，防止已领取记录在内存队列里空等导致租约过期。
     */
    @Bean(destroyMethod = "shutdown")
    @ConditionalOnMissingBean(name = ["infraScheduleWorkerExecutor"])
    fun infraScheduleWorkerExecutor(properties: InfraScheduleProperties): ExecutorService {
        val maxConcurrency = maxOf(properties.workerThreads, properties.workerQueueCapacity).coerceIn(16, 10_000)
        return BoundedVirtualThreadExecutor(maxConcurrency)
    }

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnMissingBean(name = ["infraScheduleAttemptExecutor"])
    fun infraScheduleAttemptExecutor(): ExecutorService = Executors.newVirtualThreadPerTaskExecutor()

    /**
     * Outbox 工作线程执行期间的短周期租约续约器。
     * 多线程隔离慢 SQL / 短暂锁等待，单个续约阻塞不得拖延所有在途 Outbox 的租约。
     */
    @Bean(destroyMethod = "shutdown")
    @ConditionalOnMissingBean(name = ["infraScheduleOutboxLeaseExecutor"])
    fun infraScheduleOutboxLeaseExecutor(properties: InfraScheduleProperties): ScheduledExecutorService =
        Executors.newScheduledThreadPool(properties.workerThreads.coerceIn(2, 32))

    /** 为到期扫描、慢速执行器探活和历史清理提供隔离的有界定时线程池。 */
    @Bean(destroyMethod = "shutdown")
    @ConditionalOnMissingBean(name = ["taskScheduler"])
    fun taskScheduler(properties: InfraScheduleProperties): TaskScheduler =
        ThreadPoolTaskScheduler().apply {
            poolSize = properties.schedulerThreads.coerceIn(3, 16)
            setThreadNamePrefix("infra-schedule-timer-")
        }

    @Bean
    @ConditionalOnMissingBean
    fun httpScheduleCancelClient(properties: InfraScheduleProperties) = HttpScheduleCancelClient(
        properties.executor.accessToken,
        properties.executor.authEnabled,
        properties.executor.connectTimeoutMillis,
        minOf(properties.executor.readTimeoutMillis, 5_000L)
    )

    @Bean
    @ConditionalOnMissingBean
    fun scheduleExecutorClientFactory(properties: InfraScheduleProperties): ScheduleExecutorClientFactory =
        HttpScheduleExecutorClientFactory(
            properties.executor.accessToken,
            properties.executor.authEnabled,
            properties.executor.connectTimeoutMillis,
            properties.executor.readTimeoutMillis
        )

    @Bean
    @ConditionalOnMissingBean
    fun executorRegistry(
        heartbeatRepository: ExecutorHeartbeatRepository,
        clientFactory: ScheduleExecutorClientFactory,
        properties: InfraScheduleProperties,
        routeStatRepository: RouteNodeStatRepository,
        routeCursorRepository: RouteCursorRepository,
        jobRepository: ScheduleJobRepository
    ) = ExecutorRegistry(
        heartbeatRepository,
        properties.executor.heartbeatTimeoutMillis,
        clientFactory,
        routeStatRepository,
        routeCursorRepository,
        jobRepository::countByExecutorId
    )

    @Bean
    @ConditionalOnMissingBean
    fun scheduleService(
        jobRepository: ScheduleJobRepository,
        logRepository: ScheduleExecutionLogRepository,
        triggerOutboxRepository: ScheduleTriggerOutboxRepository,
        executorRegistry: ExecutorRegistry,
        @Qualifier("infraScheduleWorkerExecutor") workerExecutor: ExecutorService,
        @Qualifier("infraScheduleAttemptExecutor") attemptExecutor: ExecutorService,
        @Qualifier("infraScheduleOutboxLeaseExecutor") outboxLeaseExecutor: ScheduledExecutorService,
        taskTracker: ExecutorTaskTracker,
        cancelClient: HttpScheduleCancelClient,
        properties: InfraScheduleProperties
    ) = ScheduleService(
        jobRepository, logRepository, triggerOutboxRepository, executorRegistry, workerExecutor, attemptExecutor,
        taskTracker, cancelClient, properties.claimLeaseMillis, properties.schedulerId,
        properties.maxExecutionMillis, outboxLeaseExecutor,
        properties.outboxMaxAttempts, properties.outboxMaxAgeMillis, properties.unreachableLogReapMillis
    )

    @Bean
    @ConditionalOnMissingBean
    fun scheduleDispatcher(
        scheduleService: ScheduleService,
        executorRegistry: ExecutorRegistry,
        properties: InfraScheduleProperties
    ) = ScheduleDispatcher(scheduleService, executorRegistry, properties)

    @Bean
    @ConditionalOnMissingBean
    fun scheduleAdminController(
        scheduleService: ScheduleService,
        executorRegistry: ExecutorRegistry,
        properties: InfraScheduleProperties
    ) = ScheduleAdminController(scheduleService, executorRegistry, properties)

    /** 注册管理 API 的冲突错误转换，保证 starter 接入方也能获得可读 409 原因。 */
    @Bean
    @ConditionalOnMissingBean
    fun scheduleAdminApiExceptionHandler() = ScheduleAdminApiExceptionHandler()

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "infra.schedule.management", name = ["auth-enabled"], havingValue = "true")
    fun scheduleAdminAccessInterceptor(properties: InfraScheduleProperties) = ScheduleAdminAccessInterceptor(properties)

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "infra.schedule.management", name = ["auth-enabled"], havingValue = "true")
    fun scheduleAdminWebConfigurer(accessInterceptor: ScheduleAdminAccessInterceptor) =
        ScheduleAdminWebConfigurer(accessInterceptor)
}

/** 限制最大并发在途任务的虚拟线程执行器；满载时立即抛出 [RejectedExecutionException] 施加背压。 */
private class BoundedVirtualThreadExecutor(maxConcurrency: Int) : AbstractExecutorService() {
    private val delegate: ExecutorService = Executors.newVirtualThreadPerTaskExecutor()
    private val permits = Semaphore(maxConcurrency)

    override fun execute(command: Runnable) {
        if (delegate.isShutdown) {
            throw RejectedExecutionException("调度工作执行器已关闭")
        }
        if (!permits.tryAcquire()) {
            throw RejectedExecutionException("调度工作执行器已达最大并发上限")
        }
        try {
            delegate.execute {
                try {
                    command.run()
                } finally {
                    permits.release()
                }
            }
        } catch (exception: RuntimeException) {
            permits.release()
            throw exception
        } catch (error: Error) {
            permits.release()
            throw error
        }
    }

    override fun shutdown() = delegate.shutdown()

    override fun shutdownNow(): MutableList<Runnable> = delegate.shutdownNow()

    override fun isShutdown(): Boolean = delegate.isShutdown

    override fun isTerminated(): Boolean = delegate.isTerminated

    override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = delegate.awaitTermination(timeout, unit)
}
