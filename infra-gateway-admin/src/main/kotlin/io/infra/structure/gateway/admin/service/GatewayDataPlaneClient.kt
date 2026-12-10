package io.infra.structure.gateway.admin.service

import io.infra.structure.gateway.admin.dto.GatewayAccessLogView
import io.infra.structure.gateway.admin.dto.GatewayMetricPointView
import io.infra.structure.gateway.admin.dto.GatewayRouteMetricView
import io.infra.structure.gateway.admin.properties.GatewayAdminProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration

/** 数据面实时指标拉取快照。 */
data class DataPlaneMetricsSnapshot(
    var totalQps: Long = 0L,
    var p99Ms: Long = 0L,
    var p50Ms: Long = 0L,
    var errorRate: Double = 0.0,
    var wafBlockedCount: Long = 0L,
    var rateLimitedCount: Long = 0L,
    var status2xxCount: Long = 0L,
    var status4xxCount: Long = 0L,
    var status5xxCount: Long = 0L,
    var activeRoutes: Int = 0,
    var revision: Int = 0,
    var uptimeSec: Long = 0L,
    var series: List<GatewayMetricPointView> = emptyList(),
    var routeMetrics: List<GatewayRouteMetricView> = emptyList(),
    var ipRuleHits: Map<String, Long> = emptyMap(),
    var consumerRpmUsed: Map<String, Long> = emptyMap()
)

/** 上游节点单次主动探活结果。 */
data class TargetProbeResult(
    val healthy: Boolean,
    val latencyMs: Int
)

/**
 * 网关数据面防腐客户端。
 *
 * 统一封装控制面向 infra-gateway 数据面发起的 HTTP 同步、实时指标与日志拉取及探活请求，
 * 所有调用均配置显式超时，数据面离线时优雅降级而不阻断控制面写操作。
 */
@Component
class GatewayDataPlaneClient(
    private val properties: GatewayAdminProperties,
    private val objectMapper: ObjectMapper
) {

    private val log = LoggerFactory.getLogger(GatewayDataPlaneClient::class.java)
    private val httpClient: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofMillis(properties.refreshTimeoutMillis))
        .followRedirects(HttpClient.Redirect.NEVER)
        .build()

    /** 通知数据面全量热重载（优先新接口 /gateway/internal/reload，失败回退旧接口 /gateway/routes/refresh）。 */
    fun notifyReload(revision: Int? = null): Boolean {
        val baseUrl = normalizedBaseUrl()
        val reloadUri = if (revision != null) {
            "$baseUrl/gateway/internal/reload?revision=$revision"
        } else {
            "$baseUrl/gateway/internal/reload"
        }
        if (postEmpty(reloadUri)) {
            return true
        }
        return postEmpty("$baseUrl/gateway/routes/refresh")
    }

    /** 拉取数据面实时指标；网关不可达时返回 null。 */
    fun fetchMetrics(range: String): DataPlaneMetricsSnapshot? {
        val encodedRange = URLEncoder.encode(range, StandardCharsets.UTF_8)
        val url = "${normalizedBaseUrl()}/gateway/internal/metrics?range=$encodedRange"
        val body = getString(url) ?: return null
        return runCatching {
            objectMapper.readValue(body, DataPlaneMetricsSnapshot::class.java)
        }.onFailure { error ->
            log.warn("解析数据面实时指标失败: {}", error.message)
        }.getOrNull()
    }

    /** 拉取数据面实时访问日志；网关不可达时返回空列表。 */
    fun fetchLogs(statusGroup: String?, keyword: String?, limit: Int): List<GatewayAccessLogView> {
        val params = buildList {
            if (!statusGroup.isNullOrBlank()) {
                add("status=${URLEncoder.encode(statusGroup.trim(), StandardCharsets.UTF_8)}")
            }
            if (!keyword.isNullOrBlank()) {
                add("keyword=${URLEncoder.encode(keyword.trim(), StandardCharsets.UTF_8)}")
            }
            add("limit=${limit.coerceIn(1, 200)}")
        }.joinToString("&")
        val url = "${normalizedBaseUrl()}/gateway/internal/logs?$params"
        val body = getString(url) ?: return emptyList()
        return runCatching {
            objectMapper.readValue(body, object : TypeReference<List<GatewayAccessLogView>>() {})
        }.onFailure { error ->
            log.warn("解析数据面访问日志失败: {}", error.message)
        }.getOrElse { emptyList() }
    }

    /** 主动探活单个上游节点地址（支持 host:port 或 http(s)://host:port）。 */
    fun probeTarget(address: String, healthPath: String): TargetProbeResult {
        val normalizedPath = if (healthPath.startsWith("/")) healthPath else "/$healthPath"
        val probeUrl = if (address.startsWith("http://") || address.startsWith("https://")) {
            address.trimEnd('/') + normalizedPath
        } else {
            "http://${address.trimEnd('/')}$normalizedPath"
        }
        val uri = runCatching { URI.create(probeUrl) }.getOrNull()
            ?: return TargetProbeResult(healthy = false, latencyMs = 0)
        if (uri.scheme != "http" && uri.scheme != "https") {
            return TargetProbeResult(healthy = false, latencyMs = 0)
        }
        val startNanos = System.nanoTime()
        return runCatching {
            val request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMillis(properties.refreshTimeoutMillis.coerceAtMost(3000L)))
                .GET()
                .build()
            val response = httpClient.send(request, HttpResponse.BodyHandlers.discarding())
            val elapsedMs = ((System.nanoTime() - startNanos) / 1_000_000L).toInt().coerceAtLeast(1)
            TargetProbeResult(healthy = response.statusCode() in 200..399, latencyMs = elapsedMs)
        }.getOrElse {
            TargetProbeResult(healthy = false, latencyMs = 0)
        }
    }

    /** 向数据面发送沙箱真实代理探针请求（仅允许指向配置的 gatewayBaseUrl）。 */
    fun sendGatewayProbe(method: String, path: String, headers: Map<String, String>): Pair<Int, String>? {
        val safePath = if (path.startsWith("/")) path else "/$path"
        val uri = runCatching { URI.create("${normalizedBaseUrl()}$safePath") }.getOrNull() ?: return null
        return runCatching {
            val builder = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMillis(properties.refreshTimeoutMillis))
            headers.forEach { (key, value) ->
                val trimmedKey = key.trim()
                if (trimmedKey.isNotEmpty() && !RESTRICTED_HEADERS.contains(trimmedKey.lowercase())) {
                    builder.header(trimmedKey, value)
                }
            }
            val upperMethod = method.uppercase()
            val bodyPublisher = if (upperMethod in setOf("POST", "PUT", "PATCH")) {
                HttpRequest.BodyPublishers.ofString("{}")
            } else {
                HttpRequest.BodyPublishers.noBody()
            }
            val request = builder.method(upperMethod, bodyPublisher).build()
            val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString())
            val preview = response.body().orEmpty().take(500)
            response.statusCode() to preview
        }.onFailure { error ->
            log.warn("沙箱真实探针请求失败: method={}, path={}, err={}", method, path, error.message)
        }.getOrNull()
    }

    private fun postEmpty(url: String): Boolean = runCatching {
        val request = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofMillis(properties.refreshTimeoutMillis))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.noBody())
            .build()
        val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString())
        response.statusCode() in 200..299
    }.onFailure { error ->
        log.warn("通知数据面失败: url={}, err={}", url, error.message)
    }.getOrDefault(false)

    private fun getString(url: String): String? = runCatching {
        val request = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofMillis(properties.refreshTimeoutMillis))
            .GET()
            .build()
        val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() in 200..299) response.body() else null
    }.getOrNull()

    private fun normalizedBaseUrl(): String = properties.gatewayBaseUrl.trimEnd('/')

    private companion object {
        val RESTRICTED_HEADERS = setOf("host", "content-length", "connection", "upgrade", "expect")
    }
}
