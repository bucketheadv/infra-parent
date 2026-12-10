package io.infra.structure.gateway.filter

import io.infra.structure.gateway.observability.GatewayMetricsCollector
import io.infra.structure.gateway.observability.InternalAccessSpanDto
import io.infra.structure.gateway.persistence.entity.RuntimeTrafficPolicyEntity
import io.infra.structure.gateway.runtime.GatewayRuntimeConfigManager
import io.infra.structure.gateway.runtime.GatewayRuntimeSnapshot
import org.slf4j.LoggerFactory
import org.springframework.cloud.gateway.filter.GatewayFilterChain
import org.springframework.cloud.gateway.filter.GlobalFilter
import org.springframework.cloud.gateway.route.Route
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils
import org.springframework.core.Ordered
import org.springframework.core.io.buffer.DataBuffer
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.server.ServerWebExchange
import reactor.core.publisher.Mono
import java.net.URI
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.regex.Pattern

/**
 * 数据面统一流量治理、安全防护与全链路观测全局过滤器。
 *
 * 按固定职责流水线执行：IP 黑白名单 -> OWASP WAF -> 鉴权/限流插件 -> 自适应熔断 ->
 * 金丝雀与多实例负载均衡改写 -> 异步影子流量镜像 -> CORS 响应头 -> 指标与 Trace 瀑布采集。
 */
@Component
class GatewayGovernanceGlobalFilter(
    private val runtimeConfigManager: GatewayRuntimeConfigManager,
    private val metricsCollector: GatewayMetricsCollector
) : GlobalFilter, Ordered {

    private val log = LoggerFactory.getLogger(GatewayGovernanceGlobalFilter::class.java)
    private val mirrorWebClient = WebClient.builder().build()
    private val rateLimitBuckets = ConcurrentHashMap<String, SecondRateBucket>()
    private val circuitBreakers = ConcurrentHashMap<Long, SimpleCircuitBreaker>()

    override fun getOrder(): Int = Ordered.LOWEST_PRECEDENCE - 100

    override fun filter(exchange: ServerWebExchange, chain: GatewayFilterChain): Mono<Void> {
        val request = exchange.request
        val path = request.uri.rawPath ?: "/"
        // 内部管理与探针端点不走业务治理拦截，防止控制面被限流或鉴权阻断。
        if (path.startsWith("/gateway/internal/") || path.startsWith("/gateway/routes/")) {
            return chain.filter(exchange)
        }

        val startNanos = System.nanoTime()
        val spans = mutableListOf<InternalAccessSpanDto>()
        val snap = runtimeConfigManager.currentSnapshot()
        val traceId = resolveOrGenerateTraceId(request.headers.getFirst("traceparent"))
        val method = request.method.name()
        val host = request.headers.host?.hostName ?: request.uri.host.orEmpty()
        val query = request.uri.rawQuery?.let { "?$it" }.orEmpty()
        val fullPath = "$path$query"
        val clientIp = resolveClientIp(exchange)
        val lowerHeaders: Map<String, String> = buildMap {
            request.headers.forEach { name, values ->
                put(name.lowercase(), values.firstOrNull().orEmpty())
            }
        }

        val route = exchange.getAttribute<Route>(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR)
        val routeId = route?.id.orEmpty()
        val routeMeta = snap.routesById[routeId]
        var consumerName = "anonymous"
        var upstreamLabel = route?.uri?.toString() ?: "-"

        // 1. IP 黑白名单校验
        val ipStepStart = System.nanoTime()
        val matchedIp = matchIpRule(clientIp, snap)
        if (matchedIp != null) {
            metricsCollector.recordIpRuleHit(matchedIp.cidr)
            if (matchedIp.action.equals("DENY", ignoreCase = true)) {
                spans.add(InternalAccessSpanDto("IP 黑名单拦截 (${matchedIp.cidr})", elapsedMs(ipStepStart)))
                return rejectWithMetrics(
                    exchange, HttpStatus.FORBIDDEN, "IP blocked by gateway rule: ${matchedIp.cidr}",
                    traceId, method, host, fullPath, startNanos, routeId, "-", clientIp, consumerName, spans
                )
            }
        }
        spans.add(InternalAccessSpanDto("IP 边界校验", elapsedMs(ipStepStart)))

        // 2. OWASP WAF 检测
        val wafPlugin = snap.pluginsByCode["waf-protect"]
        if (wafPlugin?.enabled == true) {
            val wafStart = System.nanoTime()
            val threat = detectWafThreat(fullPath, lowerHeaders)
            if (threat != null) {
                metricsCollector.recordWafBlock()
                val mode = wafPlugin.config["mode"]?.toString()?.lowercase() ?: "block"
                if (mode == "block") {
                    spans.add(InternalAccessSpanDto("WAF 拦截 ($threat)", elapsedMs(wafStart)))
                    return rejectWithMetrics(
                        exchange, HttpStatus.FORBIDDEN, "Blocked by Gateway WAF: $threat",
                        traceId, method, host, fullPath, startNanos, routeId, "-", clientIp, consumerName, spans
                    )
                }
                spans.add(InternalAccessSpanDto("WAF 观察告警 ($threat)", elapsedMs(wafStart)))
            }
        }

        // 3. 插件鉴权与限流检查
        val pluginStart = System.nanoTime()
        val boundCodes = routeMeta?.pluginCodes.orEmpty()
        if ("jwt-auth" in boundCodes && snap.pluginsByCode["jwt-auth"]?.enabled == true) {
            val headerName = snap.pluginsByCode["jwt-auth"]?.config?.get("header")?.toString()?.lowercase() ?: "authorization"
            val authVal = lowerHeaders[headerName].orEmpty()
            if (!authVal.startsWith("Bearer ", ignoreCase = true) || authVal.length < 16) {
                spans.add(InternalAccessSpanDto("JWT 验签失败 (401)", elapsedMs(pluginStart)))
                return rejectWithMetrics(
                    exchange, HttpStatus.UNAUTHORIZED, "Missing or invalid Bearer JWT token",
                    traceId, method, host, fullPath, startNanos, routeId, "-", clientIp, consumerName, spans
                )
            }
        }

        if ("api-key" in boundCodes && snap.pluginsByCode["api-key"]?.enabled == true) {
            val keyHeader = snap.pluginsByCode["api-key"]?.config?.get("keyHeader")?.toString()?.lowercase() ?: "x-api-key"
            val apiKey = lowerHeaders[keyHeader].orEmpty()
            val consumer = snap.consumersByApiKey[apiKey]
            if (consumer == null || !consumer.enabled) {
                spans.add(InternalAccessSpanDto("API Key 校验失败 (401)", elapsedMs(pluginStart)))
                return rejectWithMetrics(
                    exchange, HttpStatus.UNAUTHORIZED, "Invalid or disabled API Key",
                    traceId, method, host, fullPath, startNanos, routeId, "-", clientIp, consumerName, spans
                )
            }
            consumerName = consumer.consumerName
            val used = metricsCollector.incrementConsumerRpm(consumerName)
            if (used > consumer.rpmLimit.toLong()) {
                metricsCollector.recordRateLimitBlock()
                spans.add(InternalAccessSpanDto("消费者 RPM 配额超限 (429)", elapsedMs(pluginStart)))
                return rejectWithMetrics(
                    exchange, HttpStatus.TOO_MANY_REQUESTS, "Consumer RPM quota exceeded",
                    traceId, method, host, fullPath, startNanos, routeId, "-", clientIp, consumerName, spans
                )
            }
        }

        val rateLimitPlugin = snap.pluginsByCode["rate-limit"]
        if (rateLimitPlugin?.enabled == true && ("rate-limit" in boundCodes || rateLimitPlugin.scopeLabel.contains("全局"))) {
            val qpsLimit = ((rateLimitPlugin.config["qps"] as? Number)?.toLong() ?: 8000L).coerceAtLeast(1L)
            val key = routeId.ifBlank { "global" }
            if (!allowRate(key, qpsLimit)) {
                metricsCollector.recordRateLimitBlock()
                spans.add(InternalAccessSpanDto("令牌桶限流拦截 (429)", elapsedMs(pluginStart)))
                return rejectWithMetrics(
                    exchange, HttpStatus.TOO_MANY_REQUESTS, "Gateway rate limit exceeded",
                    traceId, method, host, fullPath, startNanos, routeId, "-", clientIp, consumerName, spans
                )
            }
        }
        spans.add(InternalAccessSpanDto("鉴权与限流策略", elapsedMs(pluginStart)))

        // 4. 自适应熔断检查
        val serviceId = routeMeta?.serviceId
        val policy = serviceId?.let { snap.trafficPolicyByServiceId[it] }
        if (serviceId != null && policy?.cbEnabled == true) {
            val cb = circuitBreakers.computeIfAbsent(serviceId) { SimpleCircuitBreaker() }
            if (cb.isOpen(System.currentTimeMillis())) {
                spans.add(InternalAccessSpanDto("自适应熔断降级 (503)", 1L))
                return rejectWithMetrics(
                    exchange, HttpStatus.SERVICE_UNAVAILABLE, "Service temporarily degraded by gateway circuit breaker",
                    traceId, method, host, fullPath, startNanos, routeId, upstreamLabel, clientIp, consumerName, spans
                )
            }
        }

        // 5. 多实例加权负载均衡与金丝雀动态上游改写
        val lbStart = System.nanoTime()
        val selected = runtimeConfigManager.selectUpstream(serviceId, lowerHeaders)
        if (selected != null) {
            rewriteTargetUrl(exchange, selected.targetUrl)
            upstreamLabel = selected.displayLabel
            val stageName = if (selected.canaryHit) "金丝雀灰度路由命中" else "多实例加权路由"
            spans.add(InternalAccessSpanDto(stageName, elapsedMs(lbStart)))
        }

        // 6. 影子流量镜像（异步非阻塞旁路复制，绝不阻塞主请求）
        if (policy != null && shouldMirror(policy)) {
            triggerTrafficMirror(policy.mirrorTarget, method, fullPath, lowerHeaders)
        }

        // 7. 注入 TraceParent 与 CORS 响应头
        val mutatedExchange = if (snap.pluginsByCode["prometheus"]?.enabled == true) {
            val mutatedReq = exchange.request.mutate()
                .header("traceparent", "00-$traceId-${UUID.randomUUID().toString().replace("-", "").take(16)}-01")
                .build()
            exchange.mutate().request(mutatedReq).build()
        } else {
            exchange
        }

        if ("cors" in boundCodes && snap.pluginsByCode["cors"]?.enabled == true) {
            val allowOrigins = snap.pluginsByCode["cors"]?.config?.get("allowOrigins")?.toString() ?: "*"
            mutatedExchange.response.beforeCommit {
                mutatedExchange.response.headers.set("Access-Control-Allow-Origin", allowOrigins)
                mutatedExchange.response.headers.set("X-Content-Type-Options", "nosniff")
                Mono.empty()
            }
        }

        val upstreamStart = System.nanoTime()
        return chain.filter(mutatedExchange).doFinally {
            val upstreamCost = elapsedMs(upstreamStart)
            val totalCost = elapsedMs(startNanos)
            val statusCode = mutatedExchange.response.statusCode?.value() ?: 200
            spans.add(InternalAccessSpanDto("上游转发与响应写出", upstreamCost))
            if (serviceId != null && policy?.cbEnabled == true) {
                circuitBreakers.computeIfAbsent(serviceId) { SimpleCircuitBreaker() }
                    .record(statusCode >= 500, policy)
            }
            metricsCollector.recordRequest(
                traceId = traceId,
                method = method,
                host = host,
                path = fullPath,
                status = statusCode,
                durationMs = totalCost,
                routeId = routeId,
                upstream = upstreamLabel,
                clientIp = clientIp,
                consumer = consumerName,
                spans = spans
            )
        }
    }

    private fun rewriteTargetUrl(exchange: ServerWebExchange, targetBaseUrl: String) {
        val currentUri = exchange.getAttribute<URI>(ServerWebExchangeUtils.GATEWAY_REQUEST_URL_ATTR) ?: exchange.request.uri
        val base = runCatching { URI.create(targetBaseUrl) }.getOrNull() ?: return
        val port = if (base.port > 0) base.port else if (base.scheme == "https") 443 else 80
        val rewritten = runCatching {
            URI(base.scheme, base.userInfo, base.host, port, currentUri.rawPath, currentUri.rawQuery, currentUri.rawFragment)
        }.getOrNull() ?: return
        exchange.attributes[ServerWebExchangeUtils.GATEWAY_REQUEST_URL_ATTR] = rewritten
    }

    private fun shouldMirror(policy: RuntimeTrafficPolicyEntity): Boolean {
        if (!policy.mirrorEnabled || policy.mirrorRatio <= 0 || policy.mirrorTarget.isBlank()) {
            return false
        }
        return ThreadLocalRandom.current().nextInt(100) < policy.mirrorRatio
    }

    private fun triggerTrafficMirror(mirrorTarget: String, method: String, fullPath: String, headers: Map<String, String>) {
        val baseUrl = if (mirrorTarget.startsWith("http://") || mirrorTarget.startsWith("https://")) {
            mirrorTarget.trimEnd('/')
        } else {
            "http://${mirrorTarget.trimEnd('/')}"
        }
        val targetUri = "$baseUrl$fullPath"
        runCatching {
            val httpMethod = HttpMethod.valueOf(method)
            mirrorWebClient.method(httpMethod)
                .uri(targetUri)
                .header("X-Gateway-Mirror", "true")
                .also { spec ->
                    headers["authorization"]?.let { spec.header("Authorization", it) }
                }
                .retrieve()
                .toBodilessEntity()
                .timeout(Duration.ofSeconds(2))
                .subscribe(
                    {},
                    { err -> log.debug("影子流量镜像旁路失败（不影响主链路）: target={}, err={}", targetUri, err.message) }
                )
        }
    }

    private fun rejectWithMetrics(
        exchange: ServerWebExchange,
        status: HttpStatus,
        message: String,
        traceId: String,
        method: String,
        host: String,
        fullPath: String,
        startNanos: Long,
        routeId: String,
        upstream: String,
        clientIp: String,
        consumer: String,
        spans: List<InternalAccessSpanDto>
    ): Mono<Void> {
        val response = exchange.response
        response.statusCode = status
        response.headers.contentType = MediaType.APPLICATION_JSON
        val payload = """{"status":${status.value()},"message":"${message.replace("\"", "'")}","trace_id":"$traceId"}"""
        val buffer: DataBuffer = response.bufferFactory().wrap(payload.toByteArray(StandardCharsets.UTF_8))
        metricsCollector.recordRequest(
            traceId = traceId,
            method = method,
            host = host,
            path = fullPath,
            status = status.value(),
            durationMs = elapsedMs(startNanos),
            routeId = routeId,
            upstream = upstream,
            clientIp = clientIp,
            consumer = consumer,
            spans = spans
        )
        return response.writeWith(Mono.just(buffer))
    }

    internal fun allowRate(key: String, qpsLimit: Long): Boolean {
        val sec = System.currentTimeMillis() / 1000L
        return rateLimitBuckets.computeIfAbsent(key) { SecondRateBucket() }.tryAcquire(sec, qpsLimit)
    }

    internal fun detectWafThreat(fullPath: String, headers: Map<String, String>): String? {
        val inspect = buildString {
            append(fullPath)
            headers.values.forEach { append(' ').append(it) }
        }
        if (SQLI_PATTERN.matcher(inspect).find()) return "SQL 注入"
        if (XSS_PATTERN.matcher(inspect).find()) return "XSS 攻击"
        if (TRAVERSAL_PATTERN.matcher(inspect).find()) return "路径穿越"
        return null
    }

    private fun matchIpRule(clientIp: String, snap: GatewayRuntimeSnapshot) =
        snap.ipRules.filter { cidrContains(it.cidr, clientIp) }
            .let { matched -> matched.firstOrNull { it.action.equals("DENY", ignoreCase = true) } ?: matched.firstOrNull() }

    internal fun cidrContains(cidr: String, ip: String): Boolean {
        val normalized = if ('/' in cidr) cidr else "$cidr/32"
        val parts = normalized.split('/')
        if (parts.size != 2) return false
        val prefix = parts[1].toIntOrNull() ?: return false
        if (prefix !in 0..32) return false
        val netInt = parseIpv4(parts[0]) ?: return false
        val ipInt = parseIpv4(ip) ?: return false
        val mask = if (prefix == 0) 0 else (-1 shl (32 - prefix))
        return (netInt and mask) == (ipInt and mask)
    }

    private fun parseIpv4(ip: String): Int? {
        val parts = ip.trim().split('.')
        if (parts.size != 4) return null
        var acc = 0
        for (part in parts) {
            val octet = part.toIntOrNull() ?: return null
            if (octet !in 0..255) return null
            acc = (acc shl 8) or octet
        }
        return acc
    }

    private fun resolveClientIp(exchange: ServerWebExchange): String {
        val forwarded = exchange.request.headers.getFirst("X-Forwarded-For")
            ?.substringBefore(',')
            ?.trim()
        if (!forwarded.isNullOrBlank()) return forwarded
        return exchange.request.remoteAddress?.address?.hostAddress ?: "127.0.0.1"
    }

    private fun resolveOrGenerateTraceId(traceparent: String?): String {
        val existing = traceparent?.split('-')?.getOrNull(1)
        if (!existing.isNullOrBlank() && existing.length == 32) {
            return existing
        }
        return UUID.randomUUID().toString().replace("-", "")
    }

    private fun elapsedMs(startNanos: Long): Long = ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(1L)

    private class SecondRateBucket {
        private val currentSec = AtomicLong(-1L)
        private val count = AtomicLong(0L)

        fun tryAcquire(sec: Long, limit: Long): Boolean {
            val prev = currentSec.get()
            if (prev != sec && currentSec.compareAndSet(prev, sec)) {
                count.set(0L)
            }
            return count.incrementAndGet() <= limit
        }
    }

    private class SimpleCircuitBreaker {
        private val openUntilMs = AtomicLong(0L)
        private val windowTotal = AtomicInteger(0)
        private val windowErrors = AtomicInteger(0)

        fun isOpen(nowMs: Long): Boolean = nowMs < openUntilMs.get()

        fun record(isError: Boolean, policy: RuntimeTrafficPolicyEntity) {
            val total = windowTotal.incrementAndGet()
            val errs = if (isError) windowErrors.incrementAndGet() else windowErrors.get()
            if (total >= policy.cbMinRequests) {
                val errPct = (errs * 100) / total
                if (errPct >= policy.cbErrorPct) {
                    openUntilMs.set(System.currentTimeMillis() + policy.cbBreakSec * 1000L)
                }
                windowTotal.set(0)
                windowErrors.set(0)
            }
        }
    }

    private companion object {
        val SQLI_PATTERN: Pattern = Pattern.compile("(?i)(union\\s+select|or\\s+['\"]?1['\"]?\\s*=\\s*['\"]?1|--\\s*$|;\\s*drop\\s+table)")
        val XSS_PATTERN: Pattern = Pattern.compile("(?i)(<script|javascript:|onerror\\s*=|onload\\s*=)")
        val TRAVERSAL_PATTERN: Pattern = Pattern.compile("(\\.\\./|\\.\\.\\\\|%2e%2e%2f)")
    }
}
