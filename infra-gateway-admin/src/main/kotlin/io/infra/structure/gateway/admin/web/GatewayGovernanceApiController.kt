package io.infra.structure.gateway.admin.web

import io.infra.structure.gateway.admin.dto.GatewayAccessLogView
import io.infra.structure.gateway.admin.dto.GatewayConsumerView
import io.infra.structure.gateway.admin.dto.GatewayIpRuleView
import io.infra.structure.gateway.admin.dto.GatewayOverviewView
import io.infra.structure.gateway.admin.dto.GatewayPendingChangeView
import io.infra.structure.gateway.admin.dto.GatewayPluginView
import io.infra.structure.gateway.admin.dto.GatewayPublishResultView
import io.infra.structure.gateway.admin.dto.GatewayReleaseView
import io.infra.structure.gateway.admin.dto.GatewaySandboxRequest
import io.infra.structure.gateway.admin.dto.GatewaySandboxResultView
import io.infra.structure.gateway.admin.dto.GatewayTlsCertView
import io.infra.structure.gateway.admin.dto.GatewayTrafficPolicyView
import io.infra.structure.gateway.admin.dto.PublishReleaseRequest
import io.infra.structure.gateway.admin.dto.SaveConsumerRequest
import io.infra.structure.gateway.admin.dto.SaveIpRuleRequest
import io.infra.structure.gateway.admin.dto.SaveTlsCertRequest
import io.infra.structure.gateway.admin.dto.SaveTrafficPolicyRequest
import io.infra.structure.gateway.admin.dto.ToggleMtlsRequest
import io.infra.structure.gateway.admin.dto.UpdatePluginRequest
import io.infra.structure.gateway.admin.service.GatewayObservabilityService
import io.infra.structure.gateway.admin.service.GatewayPluginService
import io.infra.structure.gateway.admin.service.GatewayReleaseService
import io.infra.structure.gateway.admin.service.GatewayRouteService
import io.infra.structure.gateway.admin.service.GatewaySandboxService
import io.infra.structure.gateway.admin.service.GatewaySecurityService
import io.infra.structure.gateway.admin.service.GatewayTrafficPolicyService
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 网关观测、流量治理、插件市场、安全中心、沙箱与发布回滚 REST 接口。 */
@RestController
@RequestMapping(GatewayAdminWebPaths.API_ROOT)
class GatewayGovernanceApiController(
    private val observabilityService: GatewayObservabilityService,
    private val trafficPolicyService: GatewayTrafficPolicyService,
    private val pluginService: GatewayPluginService,
    private val securityService: GatewaySecurityService,
    private val sandboxService: GatewaySandboxService,
    private val releaseService: GatewayReleaseService,
    private val routeService: GatewayRouteService
) {

    // ==================== 监控总览与访问日志 ====================

    @GetMapping(GatewayAdminWebPaths.API_OVERVIEW)
    fun overview(@RequestParam(defaultValue = "1h") range: String): GatewayOverviewView =
        observabilityService.getOverview(range)

    @GetMapping(GatewayAdminWebPaths.API_LOGS)
    fun logs(
        @RequestParam(required = false) status: String?,
        @RequestParam(required = false) keyword: String?,
        @RequestParam(defaultValue = "80") limit: Int
    ): List<GatewayAccessLogView> = observabilityService.listLogs(status, keyword, limit)

    // ==================== 灰度发布与流量治理 ====================

    @GetMapping(GatewayAdminWebPaths.API_TRAFFIC_POLICIES)
    fun trafficPolicies(): List<GatewayTrafficPolicyView> = trafficPolicyService.listViews()

    @GetMapping(GatewayAdminWebPaths.API_TRAFFIC_POLICY_BY_SERVICE)
    fun trafficPolicy(@PathVariable serviceId: Long): GatewayTrafficPolicyView =
        trafficPolicyService.getByServiceId(serviceId)

    @PostMapping(GatewayAdminWebPaths.API_TRAFFIC_POLICIES)
    fun saveTrafficPolicy(@Valid @RequestBody request: SaveTrafficPolicyRequest): ResponseEntity<GatewayTrafficPolicyView> {
        val saved = trafficPolicyService.save(request)
        routeService.notifyGatewayRefresh()
        return ResponseEntity.ok(saved)
    }

    // ==================== 插件市场与策略编排 ====================

    @GetMapping(GatewayAdminWebPaths.API_PLUGINS)
    fun plugins(): List<GatewayPluginView> = pluginService.listViews()

    @PostMapping(GatewayAdminWebPaths.API_PLUGIN_BY_CODE)
    fun updatePlugin(
        @PathVariable code: String,
        @Valid @RequestBody request: UpdatePluginRequest
    ): ResponseEntity<GatewayPluginView> {
        val updated = pluginService.update(code, request)
        routeService.notifyGatewayRefresh()
        return ResponseEntity.ok(updated)
    }

    // ==================== 安全中心：TLS 证书 ====================

    @GetMapping(GatewayAdminWebPaths.API_CERTS)
    fun certs(): List<GatewayTlsCertView> = securityService.listCerts()

    @PostMapping(GatewayAdminWebPaths.API_CERTS)
    fun saveCert(@Valid @RequestBody request: SaveTlsCertRequest): ResponseEntity<GatewayTlsCertView> =
        ResponseEntity.ok(securityService.saveCert(request))

    @PostMapping(GatewayAdminWebPaths.API_CERT_MTLS)
    fun toggleMtls(
        @PathVariable id: Long,
        @RequestBody request: ToggleMtlsRequest
    ): ResponseEntity<GatewayTlsCertView> = ResponseEntity.ok(securityService.toggleMtls(id, request.mtlsEnabled))

    @PostMapping(GatewayAdminWebPaths.API_CERT_RENEW)
    fun renewCert(@PathVariable id: Long): ResponseEntity<GatewayTlsCertView> =
        ResponseEntity.ok(securityService.renewCert(id))

    @DeleteMapping(GatewayAdminWebPaths.API_CERT_BY_ID)
    fun deleteCert(@PathVariable id: Long): ResponseEntity<Unit> {
        securityService.deleteCert(id)
        return ResponseEntity.noContent().build()
    }

    // ==================== 安全中心：API 消费者 ====================

    @GetMapping(GatewayAdminWebPaths.API_CONSUMERS)
    fun consumers(): List<GatewayConsumerView> = securityService.listConsumers()

    @PostMapping(GatewayAdminWebPaths.API_CONSUMERS)
    fun saveConsumer(@Valid @RequestBody request: SaveConsumerRequest): ResponseEntity<GatewayConsumerView> {
        val saved = securityService.saveConsumer(request)
        routeService.notifyGatewayRefresh()
        return ResponseEntity.ok(saved)
    }

    @PostMapping(GatewayAdminWebPaths.API_CONSUMER_ROTATE)
    fun rotateConsumerKey(@PathVariable id: Long): ResponseEntity<GatewayConsumerView> {
        val updated = securityService.rotateConsumerKey(id)
        routeService.notifyGatewayRefresh()
        return ResponseEntity.ok(updated)
    }

    @DeleteMapping(GatewayAdminWebPaths.API_CONSUMER_BY_ID)
    fun deleteConsumer(@PathVariable id: Long): ResponseEntity<Unit> {
        securityService.deleteConsumer(id)
        routeService.notifyGatewayRefresh()
        return ResponseEntity.noContent().build()
    }

    // ==================== 安全中心：IP 黑白名单 ====================

    @GetMapping(GatewayAdminWebPaths.API_IP_RULES)
    fun ipRules(): List<GatewayIpRuleView> = securityService.listIpRules()

    @PostMapping(GatewayAdminWebPaths.API_IP_RULES)
    fun saveIpRule(@Valid @RequestBody request: SaveIpRuleRequest): ResponseEntity<GatewayIpRuleView> {
        val saved = securityService.saveIpRule(request)
        routeService.notifyGatewayRefresh()
        return ResponseEntity.ok(saved)
    }

    @DeleteMapping(GatewayAdminWebPaths.API_IP_RULE_BY_ID)
    fun deleteIpRule(@PathVariable id: Long): ResponseEntity<Unit> {
        securityService.deleteIpRule(id)
        routeService.notifyGatewayRefresh()
        return ResponseEntity.noContent().build()
    }

    // ==================== 在线沙箱调试 ====================

    @PostMapping(GatewayAdminWebPaths.API_SANDBOX_SIMULATE)
    fun simulate(@Valid @RequestBody request: GatewaySandboxRequest): ResponseEntity<GatewaySandboxResultView> =
        ResponseEntity.ok(sandboxService.simulate(request))

    // ==================== 版本发布与回滚中心 ====================

    @GetMapping(GatewayAdminWebPaths.API_RELEASES)
    fun releases(@RequestParam(defaultValue = "30") limit: Int): List<GatewayReleaseView> =
        releaseService.listReleases(limit)

    @GetMapping(GatewayAdminWebPaths.API_RELEASES_PENDING)
    fun pendingChanges(): List<GatewayPendingChangeView> = releaseService.listPendingChanges()

    @PostMapping(GatewayAdminWebPaths.API_RELEASES_PUBLISH)
    fun publish(@RequestBody(required = false) request: PublishReleaseRequest?): ResponseEntity<GatewayPublishResultView> =
        ResponseEntity.ok(releaseService.publish(request ?: PublishReleaseRequest()))

    @PostMapping(GatewayAdminWebPaths.API_RELEASES_ROLLBACK)
    fun rollback(
        @PathVariable revision: Int,
        @RequestParam(defaultValue = "admin") operator: String
    ): ResponseEntity<GatewayPublishResultView> =
        ResponseEntity.ok(releaseService.rollback(revision, operator))
}
