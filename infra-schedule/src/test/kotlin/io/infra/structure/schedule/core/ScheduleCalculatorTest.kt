package io.infra.structure.schedule.core

import io.infra.structure.schedule.model.RouteStrategy
import io.infra.structure.schedule.model.ScheduleJob
import io.infra.structure.schedule.model.ScheduleType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ScheduleCalculatorTest {

    @Test
    fun `fixedRate nextFutureTriggerAt catches up long downtime in O(1)`() {
        val now = 1_750_000_000_000L
        val oneYearAgo = now - 365L * 24 * 3_600 * 1_000
        val job = ScheduleJob(
            id = 1L,
            name = "long-downtime-job",
            handler = "demo",
            scheduleType = ScheduleType.FIXED_RATE,
            fixedRateMillis = 1_000L,
            createTime = oneYearAgo,
            updateTime = oneYearAgo
        )

        val startNanos = System.nanoTime()
        val next = ScheduleCalculator.nextFutureTriggerAt(job, from = oneYearAgo, now = now)
        val elapsedMillis = (System.nanoTime() - startNanos) / 1_000_000

        assertTrue(next > now, "下一次触发时间必须严格晚于当前时间")
        assertTrue(next - now <= 1_000L, "追赶后应落入紧邻下一个周期内")
        assertEquals(0L, (next - oneYearAgo) % 1_000L, "追赶后必须与原始起点相位对齐")
        assertTrue(elapsedMillis < 500L, "O(1) 计算应在毫秒级完成，实际耗时: ${elapsedMillis}ms")
    }

    @Test
    fun `fixedRate rejects non-positive interval`() {
        val now = System.currentTimeMillis()
        val job = ScheduleJob(
            id = 2L,
            name = "bad-interval",
            handler = "demo",
            scheduleType = ScheduleType.FIXED_RATE,
            fixedRateMillis = 0L,
            createTime = now,
            updateTime = now
        )

        assertThrows(IllegalArgumentException::class.java) {
            ScheduleCalculator.nextFutureTriggerAt(job, from = now - 5_000L, now = now)
        }
    }

    @Test
    fun `cron without future execution throws NoNextTriggerException`() {
        val now = System.currentTimeMillis()
        val job = ScheduleJob(
            id = 3L,
            name = "impossible-date-cron",
            handler = "demo",
            scheduleType = ScheduleType.CRON,
            cron = "0 0 0 31 2 *",
            createTime = now,
            updateTime = now
        )

        assertThrows(NoNextTriggerException::class.java) {
            ScheduleCalculator.nextFutureTriggerAt(job, from = now, now = now)
        }
    }

    @Test
    fun `route strategy parses BUSY_OVER and legacy BUSYOVER`() {
        assertEquals(RouteStrategy.BUSY_OVER, RouteStrategy.parse("BUSY_OVER"))
        assertEquals(RouteStrategy.BUSY_OVER, RouteStrategy.parse("BUSYOVER"))
        assertEquals(RouteStrategy.BUSY_OVER, RouteStrategy.parse("busyover"))
    }
}
