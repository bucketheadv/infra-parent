package io.infra.structure.gateway.admin.web

import io.infra.structure.gateway.admin.dto.GatewayRouteView
import io.infra.structure.gateway.admin.dto.GatewayBackendServiceView
import io.infra.structure.gateway.admin.service.GatewayBackendServiceService
import io.infra.structure.gateway.admin.service.GatewayRouteService
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam

/** 渲染网关管理后台的 Thymeleaf 页面。 */
@Controller
class GatewayAdminPageController(
    private val routeService: GatewayRouteService,
    private val backendServiceService: GatewayBackendServiceService
) {

    /** 路由列表页。 */
    @GetMapping(GatewayAdminWebPaths.ROOT)
    fun routes(model: Model): String {
        model.addAttribute("page", "routes")
        return "gateway-routes"
    }

    /** 路由编辑页。 */
    @GetMapping(GatewayAdminWebPaths.ROUTE_EDIT)
    fun routeEdit(model: Model, @RequestParam(required = false) id: Long?): String {
        model.addAttribute("page", "routes")
        model.addAttribute("route", id?.let { routeService.getView(it) } ?: GatewayRouteView())
        return "gateway-route-edit"
    }

    /** 后端服务列表页。 */
    @GetMapping(GatewayAdminWebPaths.SERVICES)
    fun services(model: Model): String {
        model.addAttribute("page", "services")
        return "gateway-services"
    }

    /** 后端服务编辑页。 */
    @GetMapping(GatewayAdminWebPaths.SERVICE_EDIT)
    fun serviceEdit(model: Model, @RequestParam(required = false) id: Long?): String {
        model.addAttribute("page", "services")
        model.addAttribute("service", id?.let { backendServiceService.getView(it) } ?: GatewayBackendServiceView())
        return "gateway-service-edit"
    }
}
