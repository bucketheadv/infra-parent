package io.infra.structure.gateway.admin.service

import com.mybatisflex.core.query.QueryWrapper
import io.infra.structure.gateway.admin.dto.GatewayTrafficPolicyView
import io.infra.structure.gateway.admin.dto.SaveTrafficPolicyRequest
import io.infra.structure.gateway.admin.persistence.entity.GatewayBackendServiceEntity
import io.infra.structure.gateway.admin.persistence.entity.GatewayTrafficPolicyEntity
import io.infra.structure.gateway.admin.persistence.mapper.GatewayBackendServiceMapper
import io.infra.structure.gateway.admin.persistence.mapper.GatewayTrafficPolicyMapper
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 灰度分流、影子镜像与自适应熔断策略服务。 */
@Service
class GatewayTrafficPolicyService(
    private val trafficPolicyMapper: GatewayTrafficPolicyMapper,
    private val backendServiceMapper: GatewayBackendServiceMapper,
    private val releaseService: GatewayReleaseService
) {

    /** 查询所有后端服务对应的流量治理策略（未配置时返回默认视图）。 */
    fun listViews(): List<GatewayTrafficPolicyView> {
        val services = backendServiceMapper.selectListByQuery(
            QueryWrapper.create().orderByUnSafely("service_key asc")
        ).orEmpty()
        if (services.isEmpty()) {
            return emptyList()
        }
        val policyByServiceId = trafficPolicyMapper.selectListByQuery(QueryWrapper.create())
            .orEmpty()
            .associateBy { it.serviceId }
        return services.mapNotNull { service ->
            val serviceId = service.id ?: return@mapNotNull null
            toView(service, policyByServiceId[serviceId])
        }
    }

    /** 按服务 ID 查询流量治理策略。 */
    fun getByServiceId(serviceId: Long): GatewayTrafficPolicyView {
        val service = requireService(serviceId)
        val policy = trafficPolicyMapper.selectOneByQuery(QueryWrapper.create().eq("service_id", serviceId))
        return toView(service, policy)
    }

    /** 保存或更新指定服务的流量治理策略。 */
    @Transactional
    fun save(request: SaveTrafficPolicyRequest): GatewayTrafficPolicyView {
        val service = requireService(request.serviceId)
        val serviceId = requireNotNull(service.id) { "后端服务主键缺失：${service.serviceKey}" }
        if (request.mirrorEnabled) {
            require(request.mirrorTarget.isNotBlank()) { "开启影子镜像时必须填写镜像目标地址" }
        }
        if (request.headerEnabled) {
            require(request.headerKey.isNotBlank() && request.headerValue.isNotBlank()) {
                "开启 Header 染色时必须填写请求头名称和值"
            }
        }

        val now = System.currentTimeMillis()
        val existing = trafficPolicyMapper.selectOneByQuery(QueryWrapper.create().eq("service_id", serviceId))
        val saved = if (existing == null) {
            GatewayTrafficPolicyEntity(
                serviceId = serviceId,
                stableVersion = request.stableVersion.trim(),
                canaryVersion = request.canaryVersion.trim(),
                canaryWeight = request.canaryWeight,
                headerEnabled = request.headerEnabled,
                headerKey = request.headerKey.trim(),
                headerValue = request.headerValue.trim(),
                mirrorEnabled = request.mirrorEnabled,
                mirrorRatio = request.mirrorRatio,
                mirrorTarget = request.mirrorTarget.trim(),
                cbEnabled = request.cbEnabled,
                cbErrorPct = request.cbErrorPct,
                cbMinRequests = request.cbMinRequests,
                cbBreakSec = request.cbBreakSec,
                createTime = now,
                updateTime = now
            ).also(trafficPolicyMapper::insert)
        } else {
            existing.stableVersion = request.stableVersion.trim()
            existing.canaryVersion = request.canaryVersion.trim()
            existing.canaryWeight = request.canaryWeight
            existing.headerEnabled = request.headerEnabled
            existing.headerKey = request.headerKey.trim()
            existing.headerValue = request.headerValue.trim()
            existing.mirrorEnabled = request.mirrorEnabled
            existing.mirrorRatio = request.mirrorRatio
            existing.mirrorTarget = request.mirrorTarget.trim()
            existing.cbEnabled = request.cbEnabled
            existing.cbErrorPct = request.cbErrorPct
            existing.cbMinRequests = request.cbMinRequests
            existing.cbBreakSec = request.cbBreakSec
            existing.updateTime = now
            trafficPolicyMapper.update(existing)
            existing
        }
        releaseService.recordChange(
            actionType = "UPDATE",
            resource = "Traffic/${service.serviceKey}",
            detail = "灰度 ${saved.canaryWeight}% · 镜像 ${if (saved.mirrorEnabled) "${saved.mirrorRatio}%" else "关"} · 熔断 ${if (saved.cbEnabled) "${saved.cbErrorPct}%" else "关"}"
        )
        return toView(service, saved)
    }

    private fun requireService(serviceId: Long): GatewayBackendServiceEntity =
        backendServiceMapper.selectOneByQuery(QueryWrapper.create().eq("id", serviceId))
            ?: throw IllegalArgumentException("后端服务不存在：id=$serviceId")

    private fun toView(
        service: GatewayBackendServiceEntity,
        policy: GatewayTrafficPolicyEntity?
    ): GatewayTrafficPolicyView = GatewayTrafficPolicyView(
        id = policy?.id,
        serviceId = service.id ?: 0L,
        serviceKey = service.serviceKey,
        serviceName = service.serviceName,
        stableVersion = policy?.stableVersion ?: "v1",
        canaryVersion = policy?.canaryVersion ?: "v2-canary",
        canaryWeight = policy?.canaryWeight ?: 0,
        headerEnabled = policy?.headerEnabled ?: false,
        headerKey = policy?.headerKey ?: "X-Canary",
        headerValue = policy?.headerValue ?: "beta",
        mirrorEnabled = policy?.mirrorEnabled ?: false,
        mirrorRatio = policy?.mirrorRatio ?: 0,
        mirrorTarget = policy?.mirrorTarget ?: "",
        cbEnabled = policy?.cbEnabled ?: true,
        cbErrorPct = policy?.cbErrorPct ?: 5,
        cbMinRequests = policy?.cbMinRequests ?: 100,
        cbBreakSec = policy?.cbBreakSec ?: 30
    )
}
