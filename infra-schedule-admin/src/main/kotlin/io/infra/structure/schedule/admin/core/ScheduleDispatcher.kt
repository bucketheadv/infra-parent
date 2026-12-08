package io.infra.structure.schedule.admin.core

import io.infra.structure.schedule.core.ExecutorRegistry
import io.infra.structure.schedule.properties.InfraScheduleProperties
import io.infra.structure.schedule.admin.service.ScheduleService
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled

/** 定时扫描数据库中的到期任务、回收僵尸日志并分批清理历史记录。 */
class ScheduleDispatcher(
    private val scheduleService: ScheduleService,
    private val executorRegistry: ExecutorRegistry,
    private val properties: InfraScheduleProperties
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    @Scheduled(fixedDelayString = $$"${infra.schedule.scan-interval-millis:1000}")
    /** 执行到期领取和 Outbox 投递；各子步骤独立异常隔离，防止任一步失败阻断后续调度。 */
    fun dispatchDueAndOutbox() {
        if (properties.executor.enabled) {
            runCatching {
                executorRegistry.heartbeat(
                    properties.executor.group,
                    properties.executor.name ?: properties.executor.group,
                    properties.executor.address
                )
            }.onFailure { exception ->
                logger.warn("调度中心内嵌执行器心跳上报异常: {}", exception.message)
            }
        }
        runCatching {
            scheduleService.dispatchDueJobs(properties.dispatchBatchSize, properties.dispatchMaxPages)
        }.onFailure { exception ->
            logger.error("到期任务扫描异常", exception)
        }
        runCatching {
            scheduleService.dispatchTriggerOutbox(properties.dispatchBatchSize, properties.dispatchMaxPages)
        }.onFailure { exception ->
            logger.error("Outbox 触发投递扫描异常", exception)
        }
    }

    /** 探测并修复已确认不存在的僵尸执行日志。 */
    @Scheduled(fixedDelayString = $$"${infra.schedule.scan-interval-millis:1000}")
    fun reapStaleLogs() {
        runCatching {
            scheduleService.reapStaleRunningLogs(
                properties.staleRunningLogMillis,
                properties.staleRunningLogBatchSize
            )
        }.onFailure { exception ->
            logger.error("僵尸运行态日志回收异常", exception)
        }
    }

    /** 分批删除历史终态日志和已完成 Outbox，避免清理长事务影响调度。 */
    @Scheduled(fixedDelayString = $$"${infra.schedule.scan-interval-millis:1000}")
    fun cleanupHistory() {
        runCatching {
            scheduleService.cleanupFinishedLogs(
                properties.executionLogRetentionMillis,
                properties.executionLogCleanupBatchSize
            )
        }.onFailure { exception ->
            logger.error("历史执行日志清理异常", exception)
        }
        runCatching {
            scheduleService.cleanupCompletedOutbox(
                properties.triggerOutboxRetentionMillis,
                properties.triggerOutboxCleanupBatchSize
            )
        }.onFailure { exception ->
            logger.error("历史 Outbox 清理异常", exception)
        }
    }
}
