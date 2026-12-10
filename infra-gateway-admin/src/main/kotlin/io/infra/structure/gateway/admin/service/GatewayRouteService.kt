package io.infra.structure.gateway.admin.service

import com.mybatisflex.core.query.QueryWrapper
import io.infra.structure.gateway.admin.dto.SaveRouteRequest
import io.infra.structure.gateway.admin.dto.GatewayRouteView
import io.infra.structure.gateway.admin.dto.GatewayRuleRequest
import io.infra.structure.gateway.admin.persistence.entity.GatewayRouteEntity
import io.infra.structure.gateway.admin.persistence.entity.GatewayBackendServiceEntity
import io.infra.structure.gateway.admin.persistence.mapper.GatewayBackendServiceMapper
import io.infra.structure.gateway.admin.persistence.mapper.GatewayRouteMapper
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.ObjectMapper
import java.util.regex.Pattern

/** 网关路由的增删改查与启停管理。 */
@Service
class GatewayRouteService(
    private val routeMapper: GatewayRouteMapper,
    private val backendServiceMapper: GatewayBackendServiceMapper,
    private val dataPlaneClient: GatewayDataPlaneClient,
    private val releaseService: GatewayReleaseService,
    private val objectMapper: ObjectMapper
) {

    /** 查询全部路由，按优先级与主键排序。 */
    fun list(): List<GatewayRouteEntity> =
        routeMapper.selectListByQuery(
            QueryWrapper.create().orderByUnSafely("`order` asc", "id asc")
        ).orEmpty()

    /** 按主键查询单条路由。 */
    fun get(id: Long): GatewayRouteEntity =
        routeMapper.selectOneByQuery(QueryWrapper.create().eq("id", id))
            ?: throw IllegalArgumentException("路由不存在：id=$id")

    /** 面向管理端的路由模型，屏蔽 Spring Cloud Gateway 的内部 JSON 结构。 */
    fun getView(id: Long): GatewayRouteView = toView(get(id))

    /** 查询全部路由的管理端视图。 */
    fun listViews(): List<GatewayRouteView> {
        val services = backendServiceMapper.selectListByQuery(QueryWrapper.create()).orEmpty()
            .associateBy { it.id }
        return list().map { route -> toView(route, services[route.serviceId]) }
    }

    /** 保存路由：id 为空时新增，否则更新。 */
    @Transactional
    fun save(request: SaveRouteRequest): GatewayRouteEntity {
        val predicatesJson = encodeRules(request.predicateRules, RuleKind.PREDICATE)
        val filtersJson = encodeRules(request.filterRules, RuleKind.FILTER)
        val pluginCodes = request.pluginCodes.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val pluginCodesJson = objectMapper.writeValueAsString(pluginCodes)
        val routeName = request.routeName.trim().ifEmpty { request.routeId.trim() }
        val backendService = request.serviceId?.let(::getBackendService)
            ?: throw IllegalArgumentException("请选择所属后端服务")
        val requestId = request.id
        if (requestId == null) {
            assertRouteIdUnique(request.routeId)
            val now = System.currentTimeMillis()
            val entity = GatewayRouteEntity(
                serviceId = backendService.id,
                routeId = request.routeId,
                routeName = routeName,
                uri = backendService.uri,
                predicatesJson = predicatesJson,
                filtersJson = filtersJson,
                timeoutMs = request.timeoutMs,
                retries = request.retries,
                pluginCodesJson = pluginCodesJson,
                order = request.order,
                enabled = request.enabled,
                createTime = now,
                updateTime = now
            )
            routeMapper.insert(entity)
            releaseService.recordChange("CREATE", "Route/${entity.routeId}", "新建路由并指向 ${backendService.serviceKey}")
            return entity
        }
        val existing = get(requestId)
        assertRouteIdUnique(request.routeId, requestId)
        existing.routeId = request.routeId
        existing.routeName = routeName
        existing.serviceId = backendService.id
        existing.uri = backendService.uri
        existing.predicatesJson = predicatesJson
        existing.filtersJson = filtersJson
        existing.timeoutMs = request.timeoutMs
        existing.retries = request.retries
        existing.pluginCodesJson = pluginCodesJson
        existing.order = request.order
        existing.enabled = request.enabled
        existing.updateTime = System.currentTimeMillis()
        routeMapper.update(existing)
        releaseService.recordChange("UPDATE", "Route/${existing.routeId}", "更新路由规则与绑定插件（${pluginCodes.size} 项）")
        return existing
    }

    /** 切换路由启停状态。 */
    @Transactional
    fun toggle(id: Long, enabled: Boolean): GatewayRouteEntity {
        val entity = get(id)
        entity.enabled = enabled
        entity.updateTime = System.currentTimeMillis()
        routeMapper.update(entity)
        releaseService.recordChange("UPDATE", "Route/${entity.routeId}", if (enabled) "启用路由" else "停用路由")
        return entity
    }

    /** 删除路由。 */
    @Transactional
    fun delete(id: Long) {
        val existing = get(id)
        val deleted = routeMapper.deleteByQuery(QueryWrapper.create().eq("id", id))
        if (deleted == 0) {
            throw IllegalArgumentException("路由不存在：id=$id")
        }
        releaseService.recordChange("DELETE", "Route/${existing.routeId}", "删除路由规则")
    }

    /** 路由变更后通知网关刷新；刷新失败仅告警，不阻断管理操作。 */
    fun notifyGatewayRefresh() {
        dataPlaneClient.notifyReload()
    }

    /** 将统一规则模型转换为 Gateway 原生的 {name,args} 数组。 */
    private fun encodeRules(rules: List<GatewayRuleRequest>, kind: RuleKind): String {
        val definitions = rules.mapIndexed { index, rule ->
            val definition = kind.definitions.entries.firstOrNull { (type, _) ->
                type.equals(rule.type.trim(), ignoreCase = true)
            } ?: throw IllegalArgumentException("${kind.label}第 ${index + 1} 条的类型不受支持：${rule.type}")
            val params = rule.params
                .mapKeys { it.key.orEmpty().trim() }
                .mapValues { it.value.orEmpty().trim() }
            validateRule(definition.key, params, definition.value, kind, index)
            GatewayDefinitionRule(definition.key, params)
        }
        return objectMapper.writeValueAsString(definitions)
    }

    /** 校验类型、参数白名单和几个容易导致路由失效的常见配置。 */
    private fun validateRule(
        type: String,
        params: Map<String, String>,
        definition: RuleDefinition,
        kind: RuleKind,
        index: Int
    ) {
        val prefix = "${kind.label}第 ${index + 1} 条（$type）"
        require(params.keys.all { it in definition.allowedParams }) {
            "$prefix 包含不支持的参数：${params.keys.filterNot { it in definition.allowedParams }.joinToString("、")}" 
        }
        definition.requiredParams.forEach { key ->
            require(!params[key].isNullOrBlank()) { "$prefix 的参数 $key 不能为空" }
        }
        when (type) {
            "Path", "PrefixPath", "SetPath" -> require(params.values.firstOrNull { it.isNotBlank() }?.startsWith('/') == true) {
                "$prefix 的路径必须以 / 开头"
            }
            "Method" -> require(params.getValue("methods").split(',').all { it.trim() in HTTP_METHODS }) {
                "$prefix 的 methods 必须为合法 HTTP 方法，多个值以英文逗号分隔"
            }
            "StripPrefix" -> require(params.getValue("parts").toIntOrNull()?.let { it >= 0 } == true) {
                "$prefix 的 parts 必须是大于等于 0 的整数"
            }
            "RewritePath" -> runCatching { Pattern.compile(params.getValue("regexp")) }
                .getOrElse { throw IllegalArgumentException("$prefix 的 regexp 不是合法正则表达式") }
        }
    }

    /** 将库中原生定义转换为统一规则模型，兼容已保存的旧版 Path.pattern 配置。 */
    fun toView(entity: GatewayRouteEntity): GatewayRouteView = toView(
        entity,
        entity.serviceId?.let { backendServiceMapper.selectOneByQuery(QueryWrapper.create().eq("id", it)) }
    )

    private fun toView(entity: GatewayRouteEntity, backendService: GatewayBackendServiceEntity?): GatewayRouteView = GatewayRouteView(
        id = entity.id,
        routeId = entity.routeId,
        routeName = entity.routeName.ifBlank { entity.routeId },
        serviceId = backendService?.id,
        serviceKey = backendService?.serviceKey ?: "legacy-${entity.id}",
        serviceName = backendService?.serviceName ?: "未归属服务",
        uri = entity.uri,
        predicateRules = decodeRules(entity.routeId, entity.predicatesJson, RuleKind.PREDICATE),
        filterRules = decodeRules(entity.routeId, entity.filtersJson, RuleKind.FILTER),
        pluginCodes = decodePluginCodes(entity.pluginCodesJson),
        timeoutMs = entity.timeoutMs,
        retries = entity.retries,
        order = entity.order,
        enabled = entity.enabled
    )

    private fun decodePluginCodes(raw: String?): List<String> {
        if (raw.isNullOrBlank()) {
            return emptyList()
        }
        return runCatching {
            objectMapper.readValue(raw, object : TypeReference<List<String>>() {})
        }.getOrElse { emptyList() }
    }

    private fun getBackendService(id: Long): GatewayBackendServiceEntity = backendServiceMapper.selectOneByQuery(
        QueryWrapper.create().eq("id", id)
    ) ?: throw IllegalArgumentException("所属后端服务不存在：id=$id")

    private fun decodeRules(routeId: String, json: String, kind: RuleKind): List<GatewayRuleRequest> = runCatching {
        val rules = objectMapper.readValue(json, object : TypeReference<List<GatewayDefinitionRule>>() {})
        rules.map { rule ->
            val canonicalType = kind.definitions.keys.firstOrNull { it.equals(rule.name, ignoreCase = true) }
                ?: throw IllegalArgumentException("存在不受管理台支持的${kind.label}类型：${rule.name}")
            val params = rule.args.toMutableMap()
            if (canonicalType == "Path" && params["patterns"].isNullOrBlank()) {
                params.remove("pattern")?.let { params["patterns"] = it }
            }
            GatewayRuleRequest(canonicalType, params)
        }
    }.getOrElse { error ->
        throw IllegalArgumentException("路由 $routeId 的${kind.label}配置无法读取：${error.message}")
    }

    /** 校验路由 ID 在库中唯一。 */
    private fun assertRouteIdUnique(routeId: String, currentId: Long? = null) {
        val exists = routeMapper.selectOneByQuery(QueryWrapper.create().eq("route_id", routeId))
        if (exists != null && exists.id != currentId) {
            throw IllegalArgumentException("路由 ID 已存在：$routeId")
        }
    }

    private data class GatewayDefinitionRule(
        var name: String = "",
        var args: Map<String, String> = emptyMap()
    )

    private data class RuleDefinition(
        val requiredParams: Set<String>,
        val allowedParams: Set<String> = requiredParams
    )

    private enum class RuleKind(
        val label: String,
        val definitions: Map<String, RuleDefinition>
    ) {
        PREDICATE(
            "匹配条件",
            linkedMapOf(
                "Path" to RuleDefinition(setOf("patterns"), setOf("patterns", "matchTrailingSlash")),
                "Method" to RuleDefinition(setOf("methods")),
                "Host" to RuleDefinition(setOf("patterns")),
                "Header" to RuleDefinition(setOf("header", "regexp")),
                "Query" to RuleDefinition(setOf("param"), setOf("param", "regexp")),
                "Cookie" to RuleDefinition(setOf("name", "regexp")),
                "RemoteAddr" to RuleDefinition(setOf("sources"))
            )
        ),
        FILTER(
            "请求处理",
            linkedMapOf(
                "StripPrefix" to RuleDefinition(setOf("parts")),
                "PrefixPath" to RuleDefinition(setOf("prefix")),
                "RewritePath" to RuleDefinition(setOf("regexp", "replacement")),
                "SetPath" to RuleDefinition(setOf("template")),
                "AddRequestHeader" to RuleDefinition(setOf("name", "value")),
                "SetRequestHeader" to RuleDefinition(setOf("name", "value")),
                "RemoveRequestHeader" to RuleDefinition(setOf("name")),
                "AddRequestParameter" to RuleDefinition(setOf("name", "value")),
                "RemoveRequestParameter" to RuleDefinition(setOf("name")),
                "AddResponseHeader" to RuleDefinition(setOf("name", "value")),
                "SetResponseHeader" to RuleDefinition(setOf("name", "value")),
                "RemoveResponseHeader" to RuleDefinition(setOf("name"))
            )
        )
    }

    private companion object {
        val HTTP_METHODS = setOf("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
    }
}
