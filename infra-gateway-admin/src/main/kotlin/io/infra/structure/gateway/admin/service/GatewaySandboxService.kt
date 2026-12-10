package io.infra.structure.gateway.admin.service

import io.infra.structure.gateway.admin.dto.GatewayBackendServiceView
import io.infra.structure.gateway.admin.dto.GatewayConsumerView
import io.infra.structure.gateway.admin.dto.GatewayIpRuleView
import io.infra.structure.gateway.admin.dto.GatewayPluginView
import io.infra.structure.gateway.admin.dto.GatewayRouteView
import io.infra.structure.gateway.admin.dto.GatewayRuleRequest
import io.infra.structure.gateway.admin.dto.GatewaySandboxRequest
import io.infra.structure.gateway.admin.dto.GatewaySandboxResultView
import io.infra.structure.gateway.admin.dto.GatewaySandboxStepView
import io.infra.structure.gateway.admin.dto.GatewayTrafficPolicyView
import org.springframework.stereotype.Service
import org.springframework.util.AntPathMatcher
import java.util.regex.Pattern

/**
 * 在线沙箱决策演算引擎。
 *
 * 按真实数据面执行顺序评估 IP 黑白名单 -> WAF -> 路由 Predicate -> 插件策略（鉴权/限流） ->
 * Filter 路径重写 -> 金丝雀分流/上游节点选择 -> 影子镜像，并支持可选真实代理探针。
 */
@Service
class GatewaySandboxService(
    private val routeService: GatewayRouteService,
    private val backendServiceService: GatewayBackendServiceService,
    private val trafficPolicyService: GatewayTrafficPolicyService,
    private val pluginService: GatewayPluginService,
    private val securityService: GatewaySecurityService,
    private val dataPlaneClient: GatewayDataPlaneClient
) {

    private val pathMatcher = AntPathMatcher()

    /** 执行一次完整的沙箱决策演算。 */
    fun simulate(request: GatewaySandboxRequest): GatewaySandboxResultView {
        val startNanos = System.nanoTime()
        val steps = mutableListOf<GatewaySandboxStepView>()
        val normalizedHeaders = request.headers.entries.associate { (k, v) -> k.trim().lowercase() to v.trim() }
        val method = request.method.trim().uppercase()
        val host = request.host.trim().lowercase()
        val path = request.path.trim().ifEmpty { "/" }
        val clientIp = request.clientIp.trim().ifEmpty { "127.0.0.1" }

        val pluginsByCode = pluginService.listViews().associateBy { it.pluginCode }
        val ipRules = securityService.listIpRules()

        // 1. IP 黑白名单校验
        val matchedIp = matchIpRule(clientIp, ipRules)
        if (matchedIp != null && matchedIp.action == "DENY") {
            steps.add(GatewaySandboxStepView("IP 边界防护", false, "命中黑名单 ${matchedIp.cidr}（${matchedIp.reason}），拒绝访问 403"))
            return finishResult(startNanos, matched = false, status = 403, steps = steps, summary = "403 Forbidden · IP 黑名单拦截")
        }
        val ipDetail = if (matchedIp != null) "命中白名单 ${matchedIp.cidr} 放行" else "未命中黑名单，放行"
        steps.add(GatewaySandboxStepView("IP 边界防护", true, ipDetail))

        // 2. 全局 OWASP WAF 检测
        val wafPlugin = pluginsByCode["waf-protect"]
        val wafThreat = detectWafThreat(path, normalizedHeaders)
        if (wafPlugin?.enabled == true && wafThreat != null) {
            val mode = wafPlugin.config["mode"]?.toString()?.lowercase() ?: "block"
            if (mode == "block") {
                steps.add(GatewaySandboxStepView("OWASP WAF 防火墙", false, "检测到恶意特征：$wafThreat（拦截模式，返回 403）"))
                return finishResult(startNanos, matched = false, status = 403, steps = steps, summary = "403 Forbidden · WAF 拦截 ($wafThreat)")
            }
            steps.add(GatewaySandboxStepView("OWASP WAF 防火墙", true, "观察模式捕获告警：$wafThreat（记录不拦截）"))
        } else {
            steps.add(GatewaySandboxStepView("OWASP WAF 防火墙", true, "未命中 SQLi / XSS / 路径穿越特征"))
        }

        // 3. 路由 Predicate 匹配（仅匹配已启用路由，按 order 升序）
        val enabledRoutes = routeService.listViews().filter { it.enabled }
        val matchedRoute = enabledRoutes.firstOrNull { route ->
            matchesPredicates(route.predicateRules, method, host, path, clientIp, normalizedHeaders)
        }
        if (matchedRoute == null) {
            steps.add(GatewaySandboxStepView("路由断言匹配", false, "未命中任何启用路由（共检测 ${enabledRoutes.size} 条启用路由）"))
            return finishResult(startNanos, matched = false, status = 404, steps = steps, summary = "404 Not Found · 无匹配路由")
        }
        steps.add(GatewaySandboxStepView("路由断言匹配", true, "命中路由 ${matchedRoute.routeId}（${matchedRoute.routeName}，优先级 ${matchedRoute.order}）"))

        // 4. 插件鉴权与控流评估
        val consumers = securityService.listConsumers()
        val authResult = evaluateAuthPlugins(matchedRoute, pluginsByCode, consumers, normalizedHeaders, steps)
        if (authResult.blockedStatus != null) {
            return finishResult(
                startNanos,
                matched = true,
                status = authResult.blockedStatus,
                route = matchedRoute,
                consumer = authResult.consumerName,
                steps = steps,
                summary = authResult.summary
            )
        }

        // 5. Filter 路径重写演算
        val rewrittenPath = applyPathFilters(path, matchedRoute.filterRules)
        if (rewrittenPath != path) {
            steps.add(GatewaySandboxStepView("请求处理过滤链", true, "路径重写：$path → $rewrittenPath"))
        } else {
            steps.add(GatewaySandboxStepView("请求处理过滤链", true, "透传路径 $path（共 ${matchedRoute.filterRules.size} 条 Filter 规则）"))
        }

        // 6. 灰度分流、上游节点选择与影子镜像
        val serviceId = matchedRoute.serviceId
        val service = serviceId?.let { runCatching { backendServiceService.getView(it) }.getOrNull() }
        val policy = serviceId?.let { runCatching { trafficPolicyService.getByServiceId(it) }.getOrNull() }
        val routingDecision = resolveTarget(matchedRoute, service, policy, normalizedHeaders, steps)

        var finalStatus = 200
        var finalSummary = "200 OK · 路由至 ${routingDecision.targetUri}$rewrittenPath"
        if (request.liveProbe) {
            val probeResult = dataPlaneClient.sendGatewayProbe(method, path, request.headers)
            if (probeResult != null) {
                finalStatus = probeResult.first
                finalSummary = "真实探针 HTTP ${probeResult.first} · ${probeResult.second.ifBlank { "无响应体" }}"
                steps.add(GatewaySandboxStepView("数据面真实探针", probeResult.first in 200..399, "网关实测返回 HTTP ${probeResult.first}"))
            } else {
                steps.add(GatewaySandboxStepView("数据面真实探针", false, "数据面不可达，仅返回离线规则演算结果"))
            }
        }

        return finishResult(
            startNanos = startNanos,
            matched = true,
            status = finalStatus,
            route = matchedRoute,
            targetUri = routingDecision.targetUri,
            canaryHit = routingDecision.canaryHit,
            mirrorTarget = routingDecision.mirrorTarget,
            rewrittenPath = rewrittenPath,
            consumer = authResult.consumerName,
            steps = steps,
            summary = finalSummary
        )
    }

    private fun evaluateAuthPlugins(
        route: GatewayRouteView,
        pluginsByCode: Map<String, GatewayPluginView>,
        consumers: List<GatewayConsumerView>,
        headers: Map<String, String>,
        steps: MutableList<GatewaySandboxStepView>
    ): AuthEvalResult {
        var consumerName = "anonymous"
        val boundCodes = route.pluginCodes.toSet()

        if ("jwt-auth" in boundCodes && pluginsByCode["jwt-auth"]?.enabled == true) {
            val headerName = pluginsByCode["jwt-auth"]?.config?.get("header")?.toString()?.lowercase() ?: "authorization"
            val token = headers[headerName].orEmpty()
            if (!token.startsWith("Bearer ", ignoreCase = true) || token.length < 16) {
                steps.add(GatewaySandboxStepView("JWT / OIDC 鉴权", false, "缺少有效 Bearer Token（头：$headerName），返回 401"))
                return AuthEvalResult(401, consumerName, "401 Unauthorized · JWT 凭证缺失或格式非法")
            }
            steps.add(GatewaySandboxStepView("JWT / OIDC 鉴权", true, "Bearer JWT 格式校验通过"))
        }

        if ("api-key" in boundCodes && pluginsByCode["api-key"]?.enabled == true) {
            val keyHeader = pluginsByCode["api-key"]?.config?.get("keyHeader")?.toString()?.lowercase() ?: "x-api-key"
            val providedKey = headers[keyHeader].orEmpty()
            val consumer = consumers.firstOrNull { it.enabled && it.apiKey == providedKey }
            if (consumer == null) {
                steps.add(GatewaySandboxStepView("API Key 消费者校验", false, "未提供有效 $keyHeader，返回 401"))
                return AuthEvalResult(401, consumerName, "401 Unauthorized · 无效 API Key")
            }
            consumerName = consumer.consumerName
            steps.add(GatewaySandboxStepView("API Key 消费者校验", true, "匹配消费者 ${consumer.consumerName}（${consumer.tier} / ${consumer.rpmLimit} RPM）"))
        }

        val rateLimit = pluginsByCode["rate-limit"]
        if (rateLimit?.enabled == true && ("rate-limit" in boundCodes || rateLimit.scopeLabel.contains("全局"))) {
            val qps = (rateLimit.config["qps"] as? Number)?.toInt() ?: 8000
            steps.add(GatewaySandboxStepView("令牌桶限流", true, "阈值 ${qps} QPS，当前沙箱请求通过"))
        }

        val aiPlugin = pluginsByCode["ai-token-limit"]
        if ("ai-token-limit" in boundCodes && aiPlugin?.enabled == true) {
            val maxTpm = (aiPlugin.config["maxTpm"] as? Number)?.toInt() ?: 120000
            steps.add(GatewaySandboxStepView("AI Token 限额", true, "TPM 阈值 $maxTpm，主备容灾就绪"))
        }

        return AuthEvalResult(null, consumerName, "")
    }

    private fun resolveTarget(
        route: GatewayRouteView,
        service: GatewayBackendServiceView?,
        policy: GatewayTrafficPolicyView?,
        headers: Map<String, String>,
        steps: MutableList<GatewaySandboxStepView>
    ): RoutingDecision {
        if (service == null) {
            steps.add(GatewaySandboxStepView("目标上游选择", true, "直连路由 URI：${route.uri}"))
            return RoutingDecision(route.uri, false, "")
        }

        val healthyTargets = service.targets.filter { it.healthy }
        var canaryHit = false
        var chosenTarget = route.uri

        if (policy != null && policy.headerEnabled) {
            val actual = headers[policy.headerKey.lowercase()]
            if (actual != null && actual.equals(policy.headerValue, ignoreCase = true)) {
                canaryHit = true
                steps.add(GatewaySandboxStepView("金丝雀染色路由", true, "命中染色头 ${policy.headerKey}=${policy.headerValue}，优先路由至 ${policy.canaryVersion}"))
            }
        }
        if (!canaryHit && policy != null && policy.canaryWeight >= 100) {
            canaryHit = true
            steps.add(GatewaySandboxStepView("金丝雀权重分流", true, "灰度权重 100%，全量进入 ${policy.canaryVersion}"))
        } else if (!canaryHit && policy != null && policy.canaryWeight > 0) {
            steps.add(GatewaySandboxStepView("金丝雀权重分流", true, "当前权重分配：稳定 ${100 - policy.canaryWeight}% / 灰度 ${policy.canaryWeight}%"))
        }

        if (healthyTargets.isNotEmpty()) {
            val target = if (canaryHit && policy != null) {
                healthyTargets.firstOrNull { it.versionTag.contains(policy.canaryVersion, ignoreCase = true) || it.versionTag.contains("canary", ignoreCase = true) }
                    ?: healthyTargets.first()
            } else {
                healthyTargets.maxByOrNull { it.weight } ?: healthyTargets.first()
            }
            chosenTarget = "${target.address} (${target.versionTag})"
            steps.add(GatewaySandboxStepView("上游节点负载均衡", true, "按 ${service.lbStrategy} 选中健康实例 $chosenTarget（共 ${healthyTargets.size}/${service.targets.size} 健康）"))
        } else {
            steps.add(GatewaySandboxStepView("上游节点负载均衡", true, "未配置多实例节点，回退服务默认地址 ${service.uri}"))
            chosenTarget = service.uri
        }

        val mirrorTarget = if (policy != null && policy.mirrorEnabled && policy.mirrorRatio > 0 && policy.mirrorTarget.isNotBlank()) {
            steps.add(GatewaySandboxStepView("影子流量镜像", true, "按 ${policy.mirrorRatio}% 比例异步旁路复制至 ${policy.mirrorTarget}"))
            policy.mirrorTarget
        } else {
            ""
        }

        return RoutingDecision(chosenTarget, canaryHit, mirrorTarget)
    }

    private fun matchesPredicates(
        rules: List<GatewayRuleRequest>,
        method: String,
        host: String,
        path: String,
        clientIp: String,
        headers: Map<String, String>
    ): Boolean {
        if (rules.isEmpty()) {
            return false
        }
        return rules.all { rule ->
            when (rule.type) {
                "Path" -> {
                    val cleanPath = path.substringBefore('?')
                    val patterns = rule.params["patterns"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    patterns.any { pattern -> pathMatcher.match(pattern, cleanPath) || cleanPath == pattern }
                }
                "Method" -> {
                    val methods = rule.params["methods"].orEmpty().split(',').map { it.trim().uppercase() }.filter { it.isNotEmpty() }
                    method in methods
                }
                "Host" -> {
                    if (host.isEmpty()) {
                        false
                    } else {
                        val patterns = rule.params["patterns"].orEmpty().split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                        patterns.any { pattern -> pathMatcher.match(pattern.replace("**", "*"), host) || host == pattern }
                    }
                }
                "Header" -> {
                    val key = rule.params["header"].orEmpty().trim().lowercase()
                    val regexp = rule.params["regexp"].orEmpty()
                    val actual = headers[key] ?: return@all false
                    if (regexp.isBlank()) true else runCatching { Pattern.compile(regexp).matcher(actual).find() }.getOrDefault(false)
                }
                "Query" -> {
                    val queryPart = path.substringAfter('?', "")
                    val paramName = rule.params["param"].orEmpty().trim()
                    val regexp = rule.params["regexp"].orEmpty()
                    val value = queryPart.split('&').mapNotNull { kv ->
                        val parts = kv.split('=', limit = 2)
                        if (parts[0] == paramName) parts.getOrElse(1) { "" } else null
                    }.firstOrNull() ?: return@all false
                    if (regexp.isBlank()) true else runCatching { Pattern.compile(regexp).matcher(value).find() }.getOrDefault(false)
                }
                "RemoteAddr" -> {
                    val sources = rule.params["sources"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    sources.any { cidr -> cidrContains(cidr, clientIp) }
                }
                else -> true
            }
        }
    }

    private fun applyPathFilters(rawPath: String, filters: List<GatewayRuleRequest>): String {
        val query = rawPath.substringAfter('?', "")
        var path = rawPath.substringBefore('?')
        filters.forEach { filter ->
            when (filter.type) {
                "StripPrefix" -> {
                    val parts = filter.params["parts"]?.toIntOrNull() ?: 0
                    if (parts > 0) {
                        val segments = path.split('/').filter { it.isNotEmpty() }
                        path = "/" + segments.drop(parts).joinToString("/")
                    }
                }
                "PrefixPath" -> {
                    val prefix = filter.params["prefix"].orEmpty().trimEnd('/')
                    path = "$prefix/${path.trimStart('/')}"
                }
                "RewritePath" -> {
                    val regexp = filter.params["regexp"].orEmpty()
                    val replacement = filter.params["replacement"].orEmpty().replace("$\\", "$")
                    if (regexp.isNotEmpty()) {
                        path = runCatching { path.replace(Regex(regexp), replacement) }.getOrDefault(path)
                    }
                }
                "SetPath" -> {
                    val template = filter.params["template"].orEmpty()
                    if (template.isNotBlank()) path = template
                }
            }
        }
        return if (query.isNotEmpty()) "$path?$query" else path
    }

    private fun detectWafThreat(path: String, headers: Map<String, String>): String? {
        val inspectText = buildString {
            append(path)
            headers.values.forEach { append(' ').append(it) }
        }
        if (SQLI_PATTERN.matcher(inspectText).find()) return "SQL 注入特征"
        if (XSS_PATTERN.matcher(inspectText).find()) return "XSS 跨站脚本特征"
        if (TRAVERSAL_PATTERN.matcher(inspectText).find()) return "路径穿越特征"
        return null
    }

    private fun matchIpRule(clientIp: String, rules: List<GatewayIpRuleView>): GatewayIpRuleView? {
        val matched = rules.filter { cidrContains(it.cidr, clientIp) }
        return matched.firstOrNull { it.action == "DENY" } ?: matched.firstOrNull()
    }

    /** IPv4 CIDR 精确位掩码匹配。 */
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
        var result = 0
        for (part in parts) {
            val octet = part.toIntOrNull() ?: return null
            if (octet !in 0..255) return null
            result = (result shl 8) or octet
        }
        return result
    }

    private fun finishResult(
        startNanos: Long,
        matched: Boolean,
        status: Int,
        route: GatewayRouteView? = null,
        targetUri: String = "-",
        canaryHit: Boolean = false,
        mirrorTarget: String = "",
        rewrittenPath: String = "",
        consumer: String = "anonymous",
        steps: List<GatewaySandboxStepView>,
        summary: String
    ): GatewaySandboxResultView = GatewaySandboxResultView(
        matched = matched,
        status = status,
        routeId = route?.routeId.orEmpty(),
        routeName = route?.routeName.orEmpty(),
        serviceName = route?.serviceName.orEmpty(),
        targetUri = targetUri,
        canaryHit = canaryHit,
        mirrorTarget = mirrorTarget,
        rewrittenPath = rewrittenPath,
        consumerName = consumer,
        durationMs = ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(1L),
        steps = steps,
        responseSummary = summary
    )

    private data class AuthEvalResult(
        val blockedStatus: Int?,
        val consumerName: String,
        val summary: String
    )

    private data class RoutingDecision(
        val targetUri: String,
        val canaryHit: Boolean,
        val mirrorTarget: String
    )

    private companion object {
        val SQLI_PATTERN: Pattern = Pattern.compile("(?i)(union\\s+select|or\\s+['\"]?1['\"]?\\s*=\\s*['\"]?1|--\\s*$|;\\s*drop\\s+table)")
        val XSS_PATTERN: Pattern = Pattern.compile("(?i)(<script|javascript:|onerror\\s*=|onload\\s*=)")
        val TRAVERSAL_PATTERN: Pattern = Pattern.compile("(\\.\\./|\\.\\.\\\\|%2e%2e%2f)")
    }
}
