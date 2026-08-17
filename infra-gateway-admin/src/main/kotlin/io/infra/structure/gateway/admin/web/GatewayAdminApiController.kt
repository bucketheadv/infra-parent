package io.infra.structure.gateway.admin.web

import io.infra.structure.gateway.admin.dto.SaveRouteRequest
import io.infra.structure.gateway.admin.dto.ToggleRouteRequest
import io.infra.structure.gateway.admin.dto.GatewayRouteView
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

/** 网关路由管理 REST 接口。 */
@RestController
@RequestMapping(GatewayAdminWebPaths.API_ROOT)
class GatewayAdminApiController(
    private val routeService: GatewayRouteService
) {

    /** 路由列表。 */
    @GetMapping(GatewayAdminWebPaths.API_ROUTES)
    fun routes(): List<GatewayRouteView> = routeService.listViews()

    /** 单条路由。 */
    @GetMapping(GatewayAdminWebPaths.API_ROUTE_BY_ID)
    fun route(@PathVariable id: Long): GatewayRouteView = routeService.getView(id)

    /** 新建或更新路由。 */
    @PostMapping(GatewayAdminWebPaths.API_ROUTES)
    fun save(@Valid @RequestBody request: SaveRouteRequest): ResponseEntity<GatewayRouteView> {
        val entity = routeService.save(request)
        routeService.notifyGatewayRefresh()
        return ResponseEntity.ok(routeService.toView(entity))
    }

    /** 切换路由启停状态。 */
    @PostMapping(GatewayAdminWebPaths.API_ROUTE_TOGGLE)
    fun toggle(
        @PathVariable id: Long,
        @Valid @RequestBody request: ToggleRouteRequest
    ): ResponseEntity<GatewayRouteView> {
        val entity = routeService.toggle(id, request.enabled)
        routeService.notifyGatewayRefresh()
        return ResponseEntity.ok(routeService.toView(entity))
    }

    /** 删除路由。 */
    @DeleteMapping(GatewayAdminWebPaths.API_ROUTE_BY_ID)
    fun delete(@PathVariable id: Long): ResponseEntity<Unit> {
        routeService.delete(id)
        routeService.notifyGatewayRefresh()
        return ResponseEntity.noContent().build()
    }
}
