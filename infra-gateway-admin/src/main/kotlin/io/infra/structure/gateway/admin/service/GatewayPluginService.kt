package io.infra.structure.gateway.admin.service

import com.mybatisflex.core.query.QueryWrapper
import io.infra.structure.gateway.admin.dto.GatewayPluginView
import io.infra.structure.gateway.admin.dto.UpdatePluginRequest
import io.infra.structure.gateway.admin.persistence.entity.GatewayPluginEntity
import io.infra.structure.gateway.admin.persistence.mapper.GatewayPluginMapper
import io.infra.structure.gateway.admin.persistence.mapper.GatewayRouteMapper
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.ObjectMapper

/** 网关插件市场与策略参数管理服务（首次查询自动补齐 9 大内置主流插件）。 */
@Service
class GatewayPluginService(
    private val pluginMapper: GatewayPluginMapper,
    private val routeMapper: GatewayRouteMapper,
    private val releaseService: GatewayReleaseService,
    private val objectMapper: ObjectMapper
) {

    /** 查询全部插件配置视图，并附带各插件当前绑定的路由数量。 */
    fun listViews(): List<GatewayPluginView> {
        ensureDefaultPluginsInitialized()
        val plugins = pluginMapper.selectListByQuery(QueryWrapper.create().orderByUnSafely("id asc")).orEmpty()
        val bindingCounts = countRoutePluginBindings()
        return plugins.map { plugin -> toView(plugin, bindingCounts[plugin.pluginCode] ?: 0) }
    }

    /** 更新插件启用状态或 JSON 配置参数。 */
    @Transactional
    fun update(pluginCode: String, request: UpdatePluginRequest): GatewayPluginView {
        ensureDefaultPluginsInitialized()
        val existing = pluginMapper.selectOneByQuery(QueryWrapper.create().eq("plugin_code", pluginCode.trim()))
            ?: throw IllegalArgumentException("插件不存在：$pluginCode")
        request.enabled?.let { existing.enabled = it }
        request.scopeLabel?.takeIf { it.isNotBlank() }?.let { existing.scopeLabel = it.trim() }
        request.config?.let { cfg ->
            validatePluginConfig(existing.pluginCode, cfg)
            existing.configJson = objectMapper.writeValueAsString(cfg)
        }
        existing.updateTime = System.currentTimeMillis()
        pluginMapper.update(existing)

        val detail = buildString {
            if (request.enabled != null) {
                append(if (existing.enabled) "启用插件" else "停用插件")
            }
            if (request.config != null) {
                if (isNotEmpty()) append("，")
                append("更新 JSON 参数配置")
            }
        }.ifEmpty { "更新插件配置" }
        releaseService.recordChange("UPDATE", "Plugin/${existing.pluginCode}", detail)

        val bindingCounts = countRoutePluginBindings()
        return toView(existing, bindingCounts[existing.pluginCode] ?: 0)
    }

    /** 确保内置 9 大主流网关插件已落库，支持幂等调用。 */
    @Transactional
    fun ensureDefaultPluginsInitialized() {
        val existingCodes = pluginMapper.selectListByQuery(QueryWrapper.create())
            .orEmpty()
            .map { it.pluginCode }
            .toSet()
        val now = System.currentTimeMillis()
        DEFAULT_PLUGINS.forEach { preset ->
            if (preset.code !in existingCodes) {
                pluginMapper.insert(
                    GatewayPluginEntity(
                        pluginCode = preset.code,
                        pluginName = preset.name,
                        category = preset.category,
                        description = preset.description,
                        scopeLabel = preset.scopeLabel,
                        enabled = preset.enabled,
                        configJson = objectMapper.writeValueAsString(preset.defaultConfig),
                        createTime = now,
                        updateTime = now
                    )
                )
            }
        }
    }

    private fun countRoutePluginBindings(): Map<String, Int> {
        val counts = mutableMapOf<String, Int>()
        routeMapper.selectListByQuery(QueryWrapper.create()).orEmpty().forEach { route ->
            val raw = route.pluginCodesJson
            if (raw.isNullOrBlank()) {
                return@forEach
            }
            val codes = runCatching {
                objectMapper.readValue(raw, object : TypeReference<List<String>>() {})
            }.getOrElse { emptyList() }
            codes.forEach { code ->
                counts[code] = (counts[code] ?: 0) + 1
            }
        }
        return counts
    }

    private fun validatePluginConfig(pluginCode: String, config: Map<String, Any?>) {
        when (pluginCode) {
            "rate-limit" -> {
                val qps = (config["qps"] as? Number)?.toInt() ?: 0
                require(qps > 0) { "限流插件 qps 必须为正整数" }
            }
            "circuit-breaker" -> {
                val ratio = (config["errorRatio"] as? Number)?.toDouble() ?: 0.0
                require(ratio > 0.0 && ratio <= 1.0) { "熔断插件 errorRatio 需在 (0, 1] 区间内" }
            }
            "waf-protect" -> {
                val mode = config["mode"]?.toString()?.lowercase().orEmpty()
                require(mode in setOf("block", "observe")) { "WAF mode 仅支持 block 或 observe" }
            }
            "ai-token-limit" -> {
                val maxTpm = (config["maxTpm"] as? Number)?.toInt() ?: 0
                require(maxTpm > 0) { "AI Token 限额插件 maxTpm 必须为正整数" }
            }
        }
    }

    private fun toView(entity: GatewayPluginEntity, boundRouteCount: Int): GatewayPluginView {
        val configMap = runCatching {
            objectMapper.readValue(entity.configJson, object : TypeReference<Map<String, Any?>>() {})
        }.getOrElse { emptyMap() }
        val scope = if (boundRouteCount > 0 && !entity.scopeLabel.contains("全局")) {
            "${boundRouteCount} 条路由"
        } else if (boundRouteCount > 0 && entity.scopeLabel.contains("全局")) {
            "全局 + $boundRouteCount 条路由"
        } else {
            entity.scopeLabel
        }
        return GatewayPluginView(
            id = entity.id,
            pluginCode = entity.pluginCode,
            pluginName = entity.pluginName,
            category = entity.category,
            description = entity.description,
            scopeLabel = scope,
            boundRouteCount = boundRouteCount,
            enabled = entity.enabled,
            config = configMap
        )
    }

    private data class DefaultPluginSpec(
        val code: String,
        val name: String,
        val category: String,
        val description: String,
        val scopeLabel: String,
        val enabled: Boolean,
        val defaultConfig: Map<String, Any>
    )

    private companion object {
        val DEFAULT_PLUGINS = listOf(
            DefaultPluginSpec(
                code = "rate-limit",
                name = "分布式令牌桶限流",
                category = "traffic",
                description = "基于令牌桶与滑动窗口控流，支持按 IP / Consumer / 路径多维限速与突发缓冲",
                scopeLabel = "全局默认",
                enabled = true,
                defaultConfig = mapOf("algorithm" to "token_bucket", "qps" to 8000, "burst" to 1600, "rejectCode" to 429)
            ),
            DefaultPluginSpec(
                code = "circuit-breaker",
                name = "自适应熔断降级",
                category = "traffic",
                description = "监控上游 5xx 与慢调用比例，触发异常时毫秒级熔断并返回友好降级响应",
                scopeLabel = "按路由绑定",
                enabled = true,
                defaultConfig = mapOf("errorRatio" to 0.05, "slowRtMs" to 1500, "breakSeconds" to 30)
            ),
            DefaultPluginSpec(
                code = "jwt-auth",
                name = "JWT / OIDC 零信任鉴权",
                category = "auth",
                description = "边缘校验 Authorization Bearer JWT 签名结构与有效期，透传用户身份头至上游",
                scopeLabel = "按路由绑定",
                enabled = true,
                defaultConfig = mapOf("header" to "Authorization", "algorithm" to "RS256", "forwardClaims" to true)
            ),
            DefaultPluginSpec(
                code = "api-key",
                name = "API Key 消费者凭证",
                category = "auth",
                description = "校验调用方 X-API-Key 并关联分钟级配额、计费等级与 ACL 权限组",
                scopeLabel = "按路由绑定",
                enabled = true,
                defaultConfig = mapOf("keyHeader" to "X-API-Key", "hideCredentials" to true)
            ),
            DefaultPluginSpec(
                code = "waf-protect",
                name = "OWASP WAF 边缘防火墙",
                category = "security",
                description = "毫秒级检测 SQL 注入、XSS、路径穿越与高频扫描，支持拦截与观察双模式",
                scopeLabel = "全局默认",
                enabled = true,
                defaultConfig = mapOf("mode" to "block", "sqli" to true, "xss" to true, "pathTraversal" to true)
            ),
            DefaultPluginSpec(
                code = "cors",
                name = "CORS 跨域与安全响应头",
                category = "transform",
                description = "白名单域名跨域策略与 OPTIONS 预检缓存，自动补齐安全响应头",
                scopeLabel = "按路由绑定",
                enabled = true,
                defaultConfig = mapOf("allowOrigins" to "*", "allowMethods" to "GET,POST,PUT,PATCH,DELETE,OPTIONS", "maxAgeSec" to 3600)
            ),
            DefaultPluginSpec(
                code = "proxy-cache",
                name = "边缘响应加速缓存",
                category = "traffic",
                description = "缓存高并发幂等 GET 接口响应，支持 TTL 过期与命中头标注",
                scopeLabel = "按路由绑定",
                enabled = false,
                defaultConfig = mapOf("ttlSec" to 60, "cacheCodes" to "200,301", "maxEntries" to 500)
            ),
            DefaultPluginSpec(
                code = "prometheus",
                name = "OpenTelemetry 全链路观测",
                category = "observability",
                description = "自动注入 W3C TraceParent 追踪上下文并汇总 QPS、延迟分位与状态码指标",
                scopeLabel = "全局默认",
                enabled = true,
                defaultConfig = mapOf("sampleRate" to 1.0, "injectTraceparent" to true)
            ),
            DefaultPluginSpec(
                code = "ai-token-limit",
                name = "AI LLM Token 限额与容灾",
                category = "ai",
                description = "面向大模型推理场景：按 TPM/RPM 控流、超限保护与主备模型标识透传",
                scopeLabel = "按路由绑定",
                enabled = false,
                defaultConfig = mapOf("maxTpm" to 120000, "fallbackModel" to "gemini-2.5-flash", "semanticCache" to true)
            )
        )
    }
}
