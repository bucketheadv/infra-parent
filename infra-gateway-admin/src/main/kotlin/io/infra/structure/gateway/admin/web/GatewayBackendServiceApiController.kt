package io.infra.structure.gateway.admin.web

import io.infra.structure.gateway.admin.dto.GatewayBackendServiceView
import io.infra.structure.gateway.admin.dto.SaveGatewayBackendServiceRequest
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

/** 后端服务管理 REST 接口。 */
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
        return ResponseEntity.ok(backendServiceService.getView(service.id!!))
    }

    @DeleteMapping(GatewayAdminWebPaths.API_SERVICE_BY_ID)
    fun delete(@PathVariable id: Long): ResponseEntity<Unit> {
        backendServiceService.delete(id)
        return ResponseEntity.noContent().build()
    }
}
