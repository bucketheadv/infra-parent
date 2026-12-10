package io.infra.structure.gateway.observability

import com.fasterxml.jackson.annotation.JsonProperty
import org.springframework.stereotype.Component
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.LongAdder

/** 数据面与控制面严格对齐的 snake_case 观测 DTO。 */
data class InternalMetricPointDto(
    @field:JsonProperty("label") val label: String,
    @field:JsonProperty("timestamp") val timestamp: Long,
    @field:JsonProperty("qps") val qps: Long,
    @field:JsonProperty("p99_ms") val p99Ms: Long,
    @field:JsonProperty("p50_ms") val p50Ms: Long,
    @field:JsonProperty("error_rate") val errorRate: Double
)

data class InternalRouteMetricDto(
    @field:JsonProperty("route_id") val routeId: String,
    @field:JsonProperty("qps") val qps: Long,
    @field:JsonProperty("p99_ms") val p99Ms: Long,
    @field:JsonProperty("error_rate") val errorRate: Double,
    @field:JsonProperty("total_requests") val totalRequests: Long
)

data class InternalMetricsSnapshotDto(
    @field:JsonProperty("total_qps") val totalQps: Long,
    @field:JsonProperty("p99_ms") val p99Ms: Long,
    @field:JsonProperty("p50_ms") val p50Ms: Long,
    @field:JsonProperty("error_rate") val errorRate: Double,
    @field:JsonProperty("waf_blocked_count") val wafBlockedCount: Long,
    @field:JsonProperty("rate_limited_count") val rateLimitedCount: Long,
    @field:JsonProperty("status2xx_count") val status2xxCount: Long,
    @field:JsonProperty("status4xx_count") val status4xxCount: Long,
    @field:JsonProperty("status5xx_count") val status5xxCount: Long,
    @field:JsonProperty("active_routes") val activeRoutes: Int,
    @field:JsonProperty("revision") val revision: Int,
    @field:JsonProperty("uptime_sec") val uptimeSec: Long,
    @field:JsonProperty("series") val series: List<InternalMetricPointDto>,
    @field:JsonProperty("route_metrics") val routeMetrics: List<InternalRouteMetricDto>,
    @field:JsonProperty("ip_rule_hits") val ipRuleHits: Map<String, Long>,
    @field:JsonProperty("consumer_rpm_used") val consumerRpmUsed: Map<String, Long>
)

data class InternalAccessSpanDto(
    @field:JsonProperty("name") val name: String,
    @field:JsonProperty("duration_ms") val durationMs: Long
)

data class InternalAccessLogDto(
    @field:JsonProperty("id") val id: String,
    @field:JsonProperty("timestamp") val timestamp: Long,
    @field:JsonProperty("time_text") val timeText: String,
    @field:JsonProperty("trace_id") val traceId: String,
    @field:JsonProperty("method") val method: String,
    @field:JsonProperty("host") val host: String,
    @field:JsonProperty("path") val path: String,
    @field:JsonProperty("status") val status: Int,
    @field:JsonProperty("duration_ms") val durationMs: Long,
    @field:JsonProperty("route_id") val routeId: String,
    @field:JsonProperty("upstream") val upstream: String,
    @field:JsonProperty("client_ip") val clientIp: String,
    @field:JsonProperty("consumer") val consumer: String,
    @field:JsonProperty("spans") val spans: List<InternalAccessSpanDto>
)

/**
 * 数据面实时指标与访问日志采集器。
 *
 * 使用有界时间桶与环形日志队列，在无外部依赖的前提下为控制面提供真实 QPS、P50/P99、错误率、
 * 各路由热度、WAF/限流拦截计数及带分阶段 Spans 的实时访问日志。
 */
@Component
class GatewayMetricsCollector {

    private val startTimeMs = System.currentTimeMillis()
    private val buckets = Array(BUCKET_COUNT) { TimeBucket() }
    private val routeStats = ConcurrentHashMap<String, RouteCounter>()
    private val ipHitCounters = ConcurrentHashMap<String, LongAdder>()
    private val consumerMinuteCounters = ConcurrentHashMap<String, MinuteWindowCounter>()
    private val recentLogs = ConcurrentLinkedDeque<InternalAccessLogDto>()

    private val wafBlocked = LongAdder()
    private val rateLimited = LongAdder()
    private val status2xx = LongAdder()
    private val status4xx = LongAdder()
    private val status5xx = LongAdder()

    /** 记录一条已完成的网关请求并写入时间桶与日志环形缓冲。 */
    fun recordRequest(
        traceId: String,
        method: String,
        host: String,
        path: String,
        status: Int,
        durationMs: Long,
        routeId: String,
        upstream: String,
        clientIp: String,
        consumer: String,
        spans: List<InternalAccessSpanDto>
    ) {
        val nowMs = System.currentTimeMillis()
        val bucketKey = nowMs / BUCKET_INTERVAL_MS
        val bucket = buckets[(bucketKey % BUCKET_COUNT).toInt()]
        bucket.resetIfStale(bucketKey)
        bucket.record(durationMs, status >= 500)

        when (status / 100) {
            2, 3 -> status2xx.increment()
            4 -> status4xx.increment()
            5 -> status5xx.increment()
        }

        if (routeId.isNotBlank()) {
            routeStats.computeIfAbsent(routeId) { RouteCounter() }.record(nowMs, durationMs, status >= 500)
        }

        val entry = InternalAccessLogDto(
            id = "log-${UUID.randomUUID().toString().take(8)}",
            timestamp = nowMs,
            timeText = TIME_FORMATTER.format(Instant.ofEpochMilli(nowMs)),
            traceId = traceId,
            method = method,
            host = host,
            path = path,
            status = status,
            durationMs = durationMs.coerceAtLeast(1L),
            routeId = routeId,
            upstream = upstream.ifBlank { "-" },
            clientIp = clientIp,
            consumer = consumer.ifBlank { "anonymous" },
            spans = spans
        )
        recentLogs.addFirst(entry)
        while (recentLogs.size > MAX_LOG_ENTRIES) {
            recentLogs.pollLast()
        }
    }

    /** 累加 WAF 拦截计数。 */
    fun recordWafBlock() {
        wafBlocked.increment()
    }

    /** 累加限流拦截计数。 */
    fun recordRateLimitBlock() {
        rateLimited.increment()
    }

    /** 累加 IP 规则命中计数。 */
    fun recordIpRuleHit(cidr: String) {
        ipHitCounters.computeIfAbsent(cidr) { LongAdder() }.increment()
    }

    /** 记录并校验消费者当前分钟请求量，返回当前分钟计数。 */
    fun incrementConsumerRpm(consumerName: String): Long {
        val currentMinute = System.currentTimeMillis() / 60_000L
        val counter = consumerMinuteCounters.computeIfAbsent(consumerName) { MinuteWindowCounter() }
        return counter.incrementAndGet(currentMinute)
    }

    /** 输出数据面当前实时指标快照。 */
    fun snapshotMetrics(activeRoutes: Int, revision: Int): InternalMetricsSnapshotDto {
        val nowMs = System.currentTimeMillis()
        val currentKey = nowMs / BUCKET_INTERVAL_MS
        val points = mutableListOf<InternalMetricPointDto>()

        for (offset in (SERIES_POINTS - 1) downTo 0) {
            val key = currentKey - offset
            val bucket = buckets[(Math.floorMod(key, BUCKET_COUNT.toLong())).toInt()]
            val snap = bucket.snapshotIfKey(key)
            val label = if (offset == 0) "实时" else "-${offset * (BUCKET_INTERVAL_MS / 1000L)}s"
            points.add(
                InternalMetricPointDto(
                    label = label,
                    timestamp = key * BUCKET_INTERVAL_MS,
                    qps = snap.qps,
                    p99Ms = snap.p99Ms,
                    p50Ms = snap.p50Ms,
                    errorRate = snap.errorRate
                )
            )
        }

        val latest = points.lastOrNull()
        val routeMetrics = routeStats.entries.map { (routeId, counter) -> counter.toDto(routeId, nowMs) }
            .sortedByDescending { it.totalRequests }

        val currentMinute = nowMs / 60_000L
        val consumerRpm = consumerMinuteCounters.entries
            .associate { (name, counter) -> name to counter.currentCount(currentMinute) }

        return InternalMetricsSnapshotDto(
            totalQps = latest?.qps ?: 0L,
            p99Ms = latest?.p99Ms ?: 0L,
            p50Ms = latest?.p50Ms ?: 0L,
            errorRate = latest?.errorRate ?: 0.0,
            wafBlockedCount = wafBlocked.sum(),
            rateLimitedCount = rateLimited.sum(),
            status2xxCount = status2xx.sum(),
            status4xxCount = status4xx.sum(),
            status5xxCount = status5xx.sum(),
            activeRoutes = activeRoutes,
            revision = revision,
            uptimeSec = ((nowMs - startTimeMs) / 1000L).coerceAtLeast(1L),
            series = points,
            routeMetrics = routeMetrics,
            ipRuleHits = ipHitCounters.mapValues { it.value.sum() },
            consumerRpmUsed = consumerRpm
        )
    }

    /** 查询最近访问日志（按状态码分组和关键词过滤）。 */
    fun queryLogs(statusGroup: String?, keyword: String?, limit: Int): List<InternalAccessLogDto> {
        val kw = keyword?.trim()?.lowercase().orEmpty()
        val group = statusGroup?.trim()?.lowercase().orEmpty()
        return recentLogs.asSequence()
            .filter { log ->
                when (group) {
                    "2xx" -> log.status in 200..399
                    "4xx" -> log.status in 400..499
                    "5xx" -> log.status >= 500
                    else -> true
                }
            }
            .filter { log ->
                kw.isEmpty() ||
                    log.path.lowercase().contains(kw) ||
                    log.traceId.lowercase().contains(kw) ||
                    log.routeId.lowercase().contains(kw) ||
                    log.consumer.lowercase().contains(kw) ||
                    log.clientIp.contains(kw)
            }
            .take(limit.coerceIn(1, 200))
            .toList()
    }

    private data class BucketSnapshot(val qps: Long, val p99Ms: Long, val p50Ms: Long, val errorRate: Double)

    private class TimeBucket {
        private val windowKey = AtomicLong(-1L)
        private val total = LongAdder()
        private val errors = LongAdder()
        private val latencies = ConcurrentLinkedDeque<Long>()

        @Synchronized
        fun resetIfStale(key: Long) {
            if (windowKey.get() != key) {
                windowKey.set(key)
                total.reset()
                errors.reset()
                latencies.clear()
            }
        }

        fun record(durationMs: Long, is5xx: Boolean) {
            total.increment()
            if (is5xx) errors.increment()
            if (latencies.size < MAX_BUCKET_SAMPLES) {
                latencies.addLast(durationMs.coerceAtLeast(1L))
            }
        }

        fun snapshotIfKey(expectedKey: Long): BucketSnapshot {
            if (windowKey.get() != expectedKey) {
                return BucketSnapshot(0L, 0L, 0L, 0.0)
            }
            val count = total.sum()
            if (count <= 0L) {
                return BucketSnapshot(0L, 0L, 0L, 0.0)
            }
            val sorted = latencies.toList().sorted()
            val p50 = percentile(sorted, 0.50)
            val p99 = percentile(sorted, 0.99)
            val errRate = Math.round((errors.sum().toDouble() * 10000.0) / count.toDouble()) / 100.0
            val qps = (count / (BUCKET_INTERVAL_MS / 1000L)).coerceAtLeast(1L)
            return BucketSnapshot(qps, p99, p50, errRate)
        }
    }

    private class RouteCounter {
        private val total = LongAdder()
        private val errors = LongAdder()
        private val recentMinuteKey = AtomicLong(-1L)
        private val recentMinuteCount = LongAdder()
        private val latencies = ConcurrentLinkedDeque<Long>()

        fun record(nowMs: Long, durationMs: Long, is5xx: Boolean) {
            total.increment()
            if (is5xx) errors.increment()
            val minute = nowMs / 60_000L
            if (recentMinuteKey.get() != minute) {
                recentMinuteKey.set(minute)
                recentMinuteCount.reset()
            }
            recentMinuteCount.increment()
            latencies.addLast(durationMs.coerceAtLeast(1L))
            while (latencies.size > 120) {
                latencies.pollFirst()
            }
        }

        fun toDto(routeId: String, nowMs: Long): InternalRouteMetricDto {
            val totalCount = total.sum()
            val sorted = latencies.toList().sorted()
            val minute = nowMs / 60_000L
            val minuteHits = if (recentMinuteKey.get() == minute) recentMinuteCount.sum() else 0L
            val errRate = if (totalCount == 0L) 0.0 else Math.round((errors.sum().toDouble() * 10000.0) / totalCount.toDouble()) / 100.0
            return InternalRouteMetricDto(
                routeId = routeId,
                qps = minuteHits / 60L,
                p99Ms = percentile(sorted, 0.99),
                errorRate = errRate,
                totalRequests = totalCount
            )
        }
    }

    private class MinuteWindowCounter {
        private val minuteKey = AtomicLong(-1L)
        private val count = AtomicLong(0L)

        fun incrementAndGet(currentMinute: Long): Long {
            val prev = minuteKey.get()
            if (prev != currentMinute && minuteKey.compareAndSet(prev, currentMinute)) {
                count.set(0L)
            }
            return count.incrementAndGet()
        }

        fun currentCount(currentMinute: Long): Long = if (minuteKey.get() == currentMinute) count.get() else 0L
    }

    private companion object {
        const val BUCKET_COUNT = 60
        const val BUCKET_INTERVAL_MS = 10_000L
        const val SERIES_POINTS = 24
        const val MAX_BUCKET_SAMPLES = 200
        const val MAX_LOG_ENTRIES = 500
        val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.systemDefault())

        fun percentile(sorted: List<Long>, p: Double): Long {
            if (sorted.isEmpty()) return 0L
            val index = ((sorted.size - 1) * p).toInt().coerceIn(0, sorted.lastIndex)
            return sorted[index]
        }
    }
}
