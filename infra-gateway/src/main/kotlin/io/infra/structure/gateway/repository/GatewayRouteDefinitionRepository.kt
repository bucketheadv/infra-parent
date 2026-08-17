package io.infra.structure.gateway.repository

import com.mybatisflex.core.query.QueryWrapper
import io.infra.structure.gateway.persistence.entity.GatewayRouteEntity
import io.infra.structure.gateway.persistence.mapper.GatewayRouteMapper
import org.springframework.cloud.gateway.filter.FilterDefinition
import org.springframework.cloud.gateway.handler.predicate.PredicateDefinition
import org.springframework.cloud.gateway.route.RouteDefinition
import org.springframework.cloud.gateway.route.RouteDefinitionRepository
import org.springframework.cloud.gateway.support.NotFoundException
import org.springframework.stereotype.Component
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.ObjectMapper
import java.net.URI

/**
 * 从数据库读取并管理网关路由定义。
 *
 * 路由表 [GatewayRouteEntity] 由管理后台（infra-gateway-admin）维护；这里将持久化记录
 * 转换为 Spring Cloud Gateway 的 [RouteDefinition]，仅在启用的路由中加载。
 */
@Component
class GatewayRouteDefinitionRepository(
    private val routeMapper: GatewayRouteMapper,
    private val objectMapper: ObjectMapper
) : RouteDefinitionRepository {

    override fun getRouteDefinitions(): Flux<RouteDefinition> = Flux.fromIterable(
        routeMapper
            .selectListByQuery(QueryWrapper.create().eq("enabled", true).orderByUnSafely("`order` asc", "id asc"))
            .orEmpty()
            .mapNotNull(::toRouteDefinition)
    )

    override fun save(route: Mono<RouteDefinition>): Mono<Void> =
        route.flatMap { definition -> Mono.fromRunnable { saveRoute(definition) } }

    override fun delete(routeId: Mono<String>): Mono<Void> =
        routeId.flatMap { id -> Mono.fromRunnable { deleteRoute(id) } }

    /** 保存（新增或更新）一条路由定义到数据库。 */
    private fun saveRoute(definition: RouteDefinition) {
        val now = System.currentTimeMillis()
        val routeId = definition.id ?: throw IllegalArgumentException("路由 ID 不能为空")
        val existing = routeMapper.selectOneByQuery(QueryWrapper.create().eq("route_id", routeId))
        val entity = if (existing == null) {
            GatewayRouteEntity(
                routeId = routeId,
                uri = definition.uri.toString(),
                predicatesJson = objectMapper.writeValueAsString(definition.predicates),
                filtersJson = objectMapper.writeValueAsString(definition.filters),
                order = definition.order,
                enabled = true,
                createTime = now,
                updateTime = now
            )
        } else {
            existing.uri = definition.uri.toString()
            existing.predicatesJson = objectMapper.writeValueAsString(definition.predicates)
            existing.filtersJson = objectMapper.writeValueAsString(definition.filters)
            existing.order = definition.order
            existing.updateTime = now
            existing
        }
        if (existing == null) {
            routeMapper.insert(entity)
        } else {
            routeMapper.update(existing)
        }
    }

    /** 按路由 ID 删除一条路由定义。 */
    private fun deleteRoute(routeId: String) {
        val deleted = routeMapper.deleteByQuery(QueryWrapper.create().eq("route_id", routeId))
        if (deleted == 0) {
            throw NotFoundException("路由不存在：$routeId")
        }
    }

    /** 将持久化记录转换为路由定义；断言/过滤器 JSON 无法解析时跳过该路由并记录日志。 */
    private fun toRouteDefinition(entity: GatewayRouteEntity): RouteDefinition? {
        val uri = runCatching { URI.create(entity.uri) }.getOrNull()
            ?: throw IllegalArgumentException("路由 ${entity.routeId} 的 URI 非法：${entity.uri}")
        return RouteDefinition().apply {
            setId(entity.routeId)
            setUri(uri)
            setOrder(entity.order)
            predicates = runCatching {
                objectMapper.readValue(entity.predicatesJson, object : TypeReference<List<PredicateDefinition>>() {})
            }.getOrElse {
                emptyList()
            }
            filters = runCatching {
                objectMapper.readValue(entity.filtersJson, object : TypeReference<List<FilterDefinition>>() {})
            }.getOrElse {
                emptyList()
            }
        }
    }
}
