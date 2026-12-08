package io.infra.structure.schedule.core

import io.infra.structure.schedule.model.ScheduleJob
import io.infra.structure.schedule.model.ScheduleType
import org.springframework.scheduling.support.CronExpression
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** 表示任务的 Cron 表达式已没有未来的触发时间。 */
class NoNextTriggerException(message: String) : IllegalStateException(message)

object ScheduleCalculator {
    /** 校验触发配置和执行策略中的所有范围约束。 */
    fun validate(job: ScheduleJob) {
        require(job.name.isNotBlank()) { "任务名称不能为空" }
        require(job.handler.isNotBlank()) { "任务处理器不能为空" }
        require(job.maxRetryCount >= 0) { "最大重试次数不能小于 0" }
        require(job.retryIntervalMillis >= 0) { "重试间隔不能小于 0" }
        require(job.timeoutSeconds >= 0) { "超时时间不能小于 0" }
        when (job.scheduleType) {
            ScheduleType.CRON -> CronExpression.parse(requireNotNull(job.cron) { "Cron 任务缺少表达式" })
            ScheduleType.FIXED_RATE -> require((job.fixedRateMillis ?: 0) > 0) { "固定间隔必须大于 0" }
        }
    }

    /** 从 [from] 时间点之后计算首次触发时间。 */
    fun nextTriggerAt(job: ScheduleJob, from: Long): Long = when (job.scheduleType) {
        ScheduleType.CRON -> CronExpression.parse(requireNotNull(job.cron)).next(
            ZonedDateTime.ofInstant(Instant.ofEpochMilli(from), ZoneId.systemDefault())
        )?.toInstant()?.toEpochMilli() ?: throw NoNextTriggerException("Cron 表达式没有下一次执行时间: ${job.cron}")
        ScheduleType.FIXED_RATE -> {
            val interval = requireNotNull(job.fixedRateMillis) { "固定间隔任务缺少间隔配置" }
            require(interval > 0) { "固定间隔必须大于 0: $interval" }
            from + interval
        }
    }

    /**
     * 计算严格晚于 [now] 的下一次触发时间。
     * 固定间隔与 Cron 均以 O(1) 方式跳过停机期间错过的周期，避免长时间停机恢复时死循环卡死调度线程。
     */
    fun nextFutureTriggerAt(job: ScheduleJob, from: Long, now: Long): Long = when (job.scheduleType) {
        ScheduleType.CRON -> nextTriggerAt(job, maxOf(from, now))
        ScheduleType.FIXED_RATE -> {
            val interval = requireNotNull(job.fixedRateMillis) { "固定间隔任务缺少间隔配置" }
            require(interval > 0) { "固定间隔必须大于 0: $interval" }
            if (from > now) {
                from + interval
            } else {
                val missedSteps = (now - from) / interval + 1
                from + missedSteps * interval
            }
        }
    }

    /**
     * 预览即将到来的若干次调度时间。
     * 若任务已有未来的 [ScheduleJob.nextTriggerAt]，则以其作为第一次，再向后推算。
     */
    fun nextTriggerTimes(job: ScheduleJob, now: Long, count: Int): List<Long> {
        require(count > 0) { "预览次数必须大于 0" }
        val times = ArrayList<Long>(count)
        var cursor = now
        val scheduled = job.nextTriggerAt
        if (scheduled != null && scheduled > now) {
            times += scheduled
            cursor = scheduled
        }
        while (times.size < count) {
            val next = nextTriggerAt(job, cursor)
            times += next
            cursor = next
        }
        return times
    }
}
