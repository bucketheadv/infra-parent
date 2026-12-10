package io.infra.structure.gateway.admin.service

import com.mybatisflex.core.query.QueryWrapper
import io.infra.structure.gateway.admin.dto.GatewayBackendServiceView
import io.infra.structure.gateway.admin.dto.GatewayUpstreamTargetView
import io.infra.structure.gateway.admin.dto.SaveGatewayBackendServiceRequest
import io.infra.structure.gateway.admin.dto.SaveUpstreamTargetRequest
import io.infra.structure.gateway.admin.persistence.entity.GatewayBackendServiceEntity
import io.infra.structure.gateway.admin.persistence.entity.GatewayUpstreamTargetEntity
import io.infra.structure.gateway.admin.persistence.mapper.GatewayBackendServiceMapper
import io.infra.structure.gateway.admin.persistence.mapper.GatewayRouteMapper
import io.infra.structure.gateway.admin.persistence.mapper.GatewayUpstreamTargetMapper
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 管理后端服务及其上游实例节点，并在目标地址变更时同步其全部路由。 */
@Service
class GatewayBackendServiceService(
    private val backendServiceMapper: GatewayBackendServiceMapper,
    private val targetMapper: GatewayUpstreamTargetMapper,
    private val routeMapper: GatewayRouteMapper,
    private val dataPlaneClient: GatewayDataPlaneClient,
    private val releaseService: GatewayReleaseService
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
        val targetsByServiceId = targetMapper.selectListByQuery(QueryWrapper.create().orderByUnSafely("id asc"))
            .orEmpty()
            .groupBy { it.serviceId }
        return list().map { service ->
            val sid = service.id ?: 0L
            toView(service, routeCounts[sid] ?: 0, targetsByServiceId[sid].orEmpty())
        }
    }

    fun get(id: Long): GatewayBackendServiceEntity = backendServiceMapper.selectOneByQuery(
        QueryWrapper.create().eq("id", id)
    ) ?: throw IllegalArgumentException("后端服务不存在：id=$id")

    fun getView(id: Long): GatewayBackendServiceView {
        val targets = targetMapper.selectListByQuery(
            QueryWrapper.create().eq("service_id", id).orderByUnSafely("id asc")
        ).orEmpty()
        return toView(get(id), routeCount(id), targets)
    }

    @Transactional
    fun save(request: SaveGatewayBackendServiceRequest): GatewayBackendServiceEntity {
        val protocol = normalizeProtocol(request.protocol)
        val lbStrategy = normalizeLbStrategy(request.lbStrategy)
        val discoveryType = request.discoveryType.trim().ifEmpty { "STATIC" }
        val healthPath = request.healthCheckPath.trim().ifEmpty { "/actuator/health" }
        val id = request.id
        if (id == null) {
            assertServiceKeyUnique(request.serviceKey)
            val now = System.currentTimeMillis()
            val entity = GatewayBackendServiceEntity(
                serviceKey = request.serviceKey,
                serviceName = request.serviceName,
                uri = request.uri,
                protocol = protocol,
                lbStrategy = lbStrategy,
                discoveryType = discoveryType,
                healthCheckEnabled = request.healthCheckEnabled,
                healthCheckPath = healthPath,
                healthCheckIntervalSec = request.healthCheckIntervalSec,
                healthCheckThreshold = request.healthCheckThreshold,
                createTime = now,
                updateTime = now
            ).also(backendServiceMapper::insert)
            releaseService.recordChange("CREATE", "Upstream/${entity.serviceKey}", "新建上游服务集群（$protocol / $lbStrategy）")
            return entity
        }
        val existing = get(id)
        assertServiceKeyUnique(request.serviceKey, id)
        val uriChanged = existing.uri != request.uri
        existing.serviceKey = request.serviceKey
        existing.serviceName = request.serviceName
        existing.uri = request.uri
        existing.protocol = protocol
        existing.lbStrategy = lbStrategy
        existing.discoveryType = discoveryType
        existing.healthCheckEnabled = request.healthCheckEnabled
        existing.healthCheckPath = healthPath
        existing.healthCheckIntervalSec = request.healthCheckIntervalSec
        existing.healthCheckThreshold = request.healthCheckThreshold
        existing.updateTime = System.currentTimeMillis()
        backendServiceMapper.update(existing)
        if (uriChanged) {
            routeMapper.selectListByQuery(QueryWrapper.create().eq("service_id", id)).orEmpty().forEach { route ->
                route.uri = request.uri
                route.updateTime = existing.updateTime
                routeMapper.update(route)
            }
        }
        releaseService.recordChange("UPDATE", "Upstream/${existing.serviceKey}", "更新上游集群配置（$protocol / $lbStrategy）")
        return existing
    }

    @Transactional
    fun delete(id: Long) {
        val existing = get(id)
        require(routeCount(id) == 0) { "该服务下仍有路由规则，无法删除" }
        targetMapper.deleteByQuery(QueryWrapper.create().eq("service_id", id))
        val deleted = backendServiceMapper.deleteByQuery(QueryWrapper.create().eq("id", id))
        if (deleted == 0) throw IllegalArgumentException("后端服务不存在：id=$id")
        releaseService.recordChange("DELETE", "Upstream/${existing.serviceKey}", "删除后端服务及所属节点")
    }

    /** 新增或编辑上游实例节点。 */
    @Transactional
    fun saveTarget(serviceId: Long, request: SaveUpstreamTargetRequest): GatewayUpstreamTargetView {
        val service = get(serviceId)
        val now = System.currentTimeMillis()
        val targetId = request.id
        val entity = if (targetId == null) {
            GatewayUpstreamTargetEntity(
                serviceId = serviceId,
                address = request.address.trim(),
                versionTag = request.versionTag.trim(),
                weight = request.weight,
                healthy = true,
                manualDown = false,
                lastLatencyMs = 0,
                createTime = now,
                updateTime = now
            ).also(targetMapper::insert)
        } else {
            val existing = requireTarget(serviceId, targetId)
            existing.address = request.address.trim()
            existing.versionTag = request.versionTag.trim()
            existing.weight = request.weight
            existing.updateTime = now
            targetMapper.update(existing)
            existing
        }
        releaseService.recordChange("UPDATE", "Upstream/${service.serviceKey}", "保存后端实例 ${entity.address}（${entity.versionTag}, 权重 ${entity.weight}）")
        return toTargetView(entity)
    }

    /** 调整单个实例节点流量权重。 */
    @Transactional
    fun updateTargetWeight(serviceId: Long, targetId: Long, weight: Int): GatewayUpstreamTargetView {
        val service = get(serviceId)
        val existing = requireTarget(serviceId, targetId)
        existing.weight = weight.coerceIn(0, 100)
        existing.updateTime = System.currentTimeMillis()
        targetMapper.update(existing)
        releaseService.recordChange("UPDATE", "Upstream/${service.serviceKey}", "调整实例 ${existing.address} 权重为 ${existing.weight}")
        return toTargetView(existing)
    }

    /** 人工演练摘除或恢复实例节点健康状态。 */
    @Transactional
    fun toggleTargetHealth(serviceId: Long, targetId: Long, healthy: Boolean): GatewayUpstreamTargetView {
        val service = get(serviceId)
        val existing = requireTarget(serviceId, targetId)
        existing.healthy = healthy
        existing.manualDown = !healthy
        existing.updateTime = System.currentTimeMillis()
        targetMapper.update(existing)
        releaseService.recordChange(
            "UPDATE",
            "Upstream/${service.serviceKey}",
            if (healthy) "恢复实例 ${existing.address} 上线" else "人工摘除实例 ${existing.address}（故障演练）"
        )
        return toTargetView(existing)
    }

    /** 删除上游实例节点。 */
    @Transactional
    fun deleteTarget(serviceId: Long, targetId: Long) {
        val service = get(serviceId)
        val existing = requireTarget(serviceId, targetId)
        targetMapper.deleteByQuery(QueryWrapper.create().eq("id", targetId))
        releaseService.recordChange("DELETE", "Upstream/${service.serviceKey}", "移除后端实例 ${existing.address}")
    }

    /** 主动探活服务下全部未人工摘除的上游实例（HTTP 探活在事务外执行）。 */
    fun probeServiceTargets(serviceId: Long): List<GatewayUpstreamTargetView> {
        val service = get(serviceId)
        val targets = targetMapper.selectListByQuery(
            QueryWrapper.create().eq("service_id", serviceId).orderByUnSafely("id asc")
        ).orEmpty()
        val now = System.currentTimeMillis()
        targets.forEach { target ->
            if (target.manualDown) {
                return@forEach
            }
            val result = dataPlaneClient.probeTarget(target.address, service.healthCheckPath)
            target.healthy = result.healthy
            target.lastLatencyMs = result.latencyMs
            target.updateTime = now
            targetMapper.update(target)
        }
        return targets.map(::toTargetView)
    }

    private fun requireTarget(serviceId: Long, targetId: Long): GatewayUpstreamTargetEntity {
        val target = targetMapper.selectOneByQuery(QueryWrapper.create().eq("id", targetId))
            ?: throw IllegalArgumentException("上游实例不存在：id=$targetId")
        require(target.serviceId == serviceId) { "上游实例不属于当前服务" }
        return target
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

    private fun normalizeProtocol(raw: String): String = when (raw.trim().uppercase()) {
        "HTTP/2", "HTTP2", "H2" -> "HTTP/2"
        "GRPC" -> "gRPC"
        "HTTPS" -> "HTTPS"
        else -> "HTTP/1.1"
    }

    private fun normalizeLbStrategy(raw: String): String = when (raw.trim().uppercase()) {
        "LEAST_CONN" -> "LEAST_CONN"
        "EWMA" -> "EWMA"
        "CHASH" -> "CHASH"
        else -> "WRR"
    }

    private fun toView(
        entity: GatewayBackendServiceEntity,
        routeCount: Int,
        targets: List<GatewayUpstreamTargetEntity>
    ) = GatewayBackendServiceView(
        id = entity.id,
        serviceKey = entity.serviceKey,
        serviceName = entity.serviceName,
        uri = entity.uri,
        protocol = entity.protocol,
        lbStrategy = entity.lbStrategy,
        discoveryType = entity.discoveryType,
        healthCheckEnabled = entity.healthCheckEnabled,
        healthCheckPath = entity.healthCheckPath,
        healthCheckIntervalSec = entity.healthCheckIntervalSec,
        healthCheckThreshold = entity.healthCheckThreshold,
        routeCount = routeCount,
        targets = targets.map(::toTargetView)
    )

    private fun toTargetView(entity: GatewayUpstreamTargetEntity) = GatewayUpstreamTargetView(
        id = entity.id,
        serviceId = entity.serviceId,
        address = entity.address,
        versionTag = entity.versionTag,
        weight = entity.weight,
        healthy = entity.healthy,
        manualDown = entity.manualDown,
        lastLatencyMs = entity.lastLatencyMs
    )
}
