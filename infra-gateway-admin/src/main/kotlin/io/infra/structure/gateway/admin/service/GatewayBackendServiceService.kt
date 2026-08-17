package io.infra.structure.gateway.admin.service

import com.mybatisflex.core.query.QueryWrapper
import io.infra.structure.gateway.admin.dto.GatewayBackendServiceView
import io.infra.structure.gateway.admin.dto.SaveGatewayBackendServiceRequest
import io.infra.structure.gateway.admin.persistence.entity.GatewayBackendServiceEntity
import io.infra.structure.gateway.admin.persistence.mapper.GatewayBackendServiceMapper
import io.infra.structure.gateway.admin.persistence.mapper.GatewayRouteMapper
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 管理后端服务，并在目标地址变更时同步其全部路由。 */
@Service
class GatewayBackendServiceService(
    private val backendServiceMapper: GatewayBackendServiceMapper,
    private val routeMapper: GatewayRouteMapper
) {

    fun list(): List<GatewayBackendServiceEntity> = backendServiceMapper.selectListByQuery(
        QueryWrapper.create().orderByUnSafely("service_key asc")
    ).orEmpty()

    fun listViews(): List<GatewayBackendServiceView> {
        val routeCounts = routeMapper.selectListByQuery(QueryWrapper.create())
            .orEmpty()
            .mapNotNull { it.serviceId }
            .groupingBy { it }
            .eachCount()
        return list().map { toView(it, routeCounts[it.id] ?: 0) }
    }

    fun get(id: Long): GatewayBackendServiceEntity = backendServiceMapper.selectOneByQuery(
        QueryWrapper.create().eq("id", id)
    ) ?: throw IllegalArgumentException("后端服务不存在：id=$id")

    fun getView(id: Long): GatewayBackendServiceView = toView(get(id), routeCount(id))

    @Transactional
    fun save(request: SaveGatewayBackendServiceRequest): GatewayBackendServiceEntity {
        val id = request.id
        if (id == null) {
            assertServiceKeyUnique(request.serviceKey)
            val now = System.currentTimeMillis()
            return GatewayBackendServiceEntity(
                serviceKey = request.serviceKey,
                serviceName = request.serviceName,
                uri = request.uri,
                createTime = now,
                updateTime = now
            ).also(backendServiceMapper::insert)
        }
        val existing = get(id)
        assertServiceKeyUnique(request.serviceKey, id)
        val uriChanged = existing.uri != request.uri
        existing.serviceKey = request.serviceKey
        existing.serviceName = request.serviceName
        existing.uri = request.uri
        existing.updateTime = System.currentTimeMillis()
        backendServiceMapper.update(existing)
        if (uriChanged) {
            routeMapper.selectListByQuery(QueryWrapper.create().eq("service_id", id)).orEmpty().forEach { route ->
                route.uri = request.uri
                route.updateTime = existing.updateTime
                routeMapper.update(route)
            }
        }
        return existing
    }

    @Transactional
    fun delete(id: Long) {
        require(routeCount(id) == 0) { "该服务下仍有路由规则，无法删除" }
        val deleted = backendServiceMapper.deleteByQuery(QueryWrapper.create().eq("id", id))
        if (deleted == 0) throw IllegalArgumentException("后端服务不存在：id=$id")
    }

    private fun routeCount(serviceId: Long): Int = routeMapper.selectCountByQuery(
        QueryWrapper.create().eq("service_id", serviceId)
    ).toInt()

    private fun assertServiceKeyUnique(serviceKey: String, currentId: Long? = null) {
        val existing = backendServiceMapper.selectOneByQuery(QueryWrapper.create().eq("service_key", serviceKey))
        if (existing != null && existing.id != currentId) {
            throw IllegalArgumentException("服务标识已存在：$serviceKey")
        }
    }

    private fun toView(entity: GatewayBackendServiceEntity, routeCount: Int) = GatewayBackendServiceView(
        id = entity.id,
        serviceKey = entity.serviceKey,
        serviceName = entity.serviceName,
        uri = entity.uri,
        routeCount = routeCount
    )
}
