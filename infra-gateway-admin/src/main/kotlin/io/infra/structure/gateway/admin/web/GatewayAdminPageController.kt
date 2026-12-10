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

    /** 网关统一高定控制台入口（默认打开监控总览）。 */
    @GetMapping(GatewayAdminWebPaths.ROOT)
    fun consoleOverview(model: Model): String = renderConsole(model, "overview")

    /** 路由管理直达入口。 */
    @GetMapping(GatewayAdminWebPaths.ROUTES)
    fun consoleRoutes(model: Model): String = renderConsole(model, "routes")

    /** 上游服务与实例矩阵直达入口。 */
    @GetMapping(GatewayAdminWebPaths.SERVICES)
    fun consoleServices(model: Model): String = renderConsole(model, "upstreams")

    /** 灰度发布与流量治理直达入口。 */
    @GetMapping("/traffic")
    fun consoleTraffic(model: Model): String = renderConsole(model, "traffic")

    /** 插件市场直达入口。 */
    @GetMapping("/plugins")
    fun consolePlugins(model: Model): String = renderConsole(model, "plugins")

    /** 安全、TLS 证书与消费者中心直达入口。 */
    @GetMapping("/security")
    fun consoleSecurity(model: Model): String = renderConsole(model, "security")

    /** 访问日志与 Trace 瀑布直达入口。 */
    @GetMapping("/logs")
    fun consoleLogs(model: Model): String = renderConsole(model, "logs")

    /** 在线沙箱与发布回滚中心直达入口。 */
    @GetMapping("/debugger")
    fun consoleDebugger(model: Model): String = renderConsole(model, "debugger")

    /** 路由编辑页（兼容旧路径）。 */
    @GetMapping(GatewayAdminWebPaths.ROUTE_EDIT)
    fun routeEdit(model: Model, @RequestParam(required = false) id: Long?): String {
        model.addAttribute("page", "routes")
        model.addAttribute("route", id?.let { routeService.getView(it) } ?: GatewayRouteView())
        return "gateway-route-edit"
    }

    /** 后端服务编辑页（兼容旧路径）。 */
    @GetMapping(GatewayAdminWebPaths.SERVICE_EDIT)
    fun serviceEdit(model: Model, @RequestParam(required = false) id: Long?): String {
        model.addAttribute("page", "services")
        model.addAttribute("service", id?.let { backendServiceService.getView(it) } ?: GatewayBackendServiceView())
        return "gateway-service-edit"
    }

    private fun renderConsole(model: Model, initialView: String): String {
        model.addAttribute("initialView", initialView)
        return "gateway-console"
    }
}
