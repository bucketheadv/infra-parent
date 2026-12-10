package io.infra.structure.gateway.admin.web

import io.infra.structure.gateway.admin.dto.GatewayBackendServiceView
import io.infra.structure.gateway.admin.dto.GatewayUpstreamTargetView
import io.infra.structure.gateway.admin.dto.SaveGatewayBackendServiceRequest
import io.infra.structure.gateway.admin.dto.SaveUpstreamTargetRequest
import io.infra.structure.gateway.admin.dto.ToggleTargetHealthRequest
import io.infra.structure.gateway.admin.dto.UpdateTargetWeightRequest
import io.infra.structure.gateway.admin.service.GatewayBackendServiceService
import io.infra.structure.gateway.admin.service.GatewayRouteService
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 后端服务与上游实例管理 REST 接口。 */
@RestController
@RequestMapping(GatewayAdminWebPaths.API_ROOT)
class GatewayBackendServiceApiController(
    private val backendServiceService: GatewayBackendServiceService,
    private val routeService: GatewayRouteService
) {

    @GetMapping(GatewayAdminWebPaths.API_SERVICES)
    fun services(): List<GatewayBackendServiceView> = backendServiceService.listViews()

    @GetMapping(GatewayAdminWebPaths.API_SERVICE_BY_ID)
    fun service(@PathVariable id: Long): GatewayBackendServiceView = backendServiceService.getView(id)

    @PostMapping(GatewayAdminWebPaths.API_SERVICES)
    fun save(@Valid @RequestBody request: SaveGatewayBackendServiceRequest): ResponseEntity<GatewayBackendServiceView> {
        val service = backendServiceService.save(request)
        routeService.notifyGatewayRefresh()
        val serviceId = requireNotNull(service.id) { "保存后端服务后缺少主键" }
        return ResponseEntity.ok(backendServiceService.getView(serviceId))
    }

    @DeleteMapping(GatewayAdminWebPaths.API_SERVICE_BY_ID)
    fun delete(@PathVariable id: Long): ResponseEntity<Unit> {
        backendServiceService.delete(id)
        routeService.notifyGatewayRefresh()
        return ResponseEntity.noContent().build()
    }

    /** 新增或编辑上游实例节点。 */
    @PostMapping(GatewayAdminWebPaths.API_SERVICE_TARGETS)
    fun saveTarget(
        @PathVariable id: Long,
        @Valid @RequestBody request: SaveUpstreamTargetRequest
    ): ResponseEntity<GatewayUpstreamTargetView> {
        val view = backendServiceService.saveTarget(id, request)
        routeService.notifyGatewayRefresh()
        return ResponseEntity.ok(view)
    }

    /** 调整单个节点权重。 */
    @PostMapping(GatewayAdminWebPaths.API_SERVICE_TARGET_WEIGHT)
    fun updateTargetWeight(
        @PathVariable id: Long,
        @PathVariable targetId: Long,
        @Valid @RequestBody request: UpdateTargetWeightRequest
    ): ResponseEntity<GatewayUpstreamTargetView> {
        val view = backendServiceService.updateTargetWeight(id, targetId, request.weight)
        routeService.notifyGatewayRefresh()
        return ResponseEntity.ok(view)
    }

    /** 人工切换节点健康状态（故障演练/恢复）。 */
    @PostMapping(GatewayAdminWebPaths.API_SERVICE_TARGET_HEALTH)
    fun toggleTargetHealth(
        @PathVariable id: Long,
        @PathVariable targetId: Long,
        @Valid @RequestBody request: ToggleTargetHealthRequest
    ): ResponseEntity<GatewayUpstreamTargetView> {
        val view = backendServiceService.toggleTargetHealth(id, targetId, request.healthy)
        routeService.notifyGatewayRefresh()
        return ResponseEntity.ok(view)
    }

    /** 删除单个上游实例节点。 */
    @DeleteMapping(GatewayAdminWebPaths.API_SERVICE_TARGET_BY_ID)
    fun deleteTarget(
        @PathVariable id: Long,
        @PathVariable targetId: Long
    ): ResponseEntity<Unit> {
        backendServiceService.deleteTarget(id, targetId)
        routeService.notifyGatewayRefresh()
        return ResponseEntity.noContent().build()
    }

    /** 触发服务下全部实例主动健康探测。 */
    @PostMapping(GatewayAdminWebPaths.API_SERVICE_TARGETS_PROBE)
    fun probeTargets(@PathVariable id: Long): ResponseEntity<List<GatewayUpstreamTargetView>> {
        val targets = backendServiceService.probeServiceTargets(id)
        routeService.notifyGatewayRefresh()
        return ResponseEntity.ok(targets)
    }
}
