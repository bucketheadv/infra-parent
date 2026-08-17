package io.infra.structure.gateway.web

import org.springframework.cloud.gateway.event.RefreshRoutesEvent
import org.springframework.context.ApplicationEventPublisher
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * 网关路由刷新接口。
 *
 * 管理后台（infra-gateway-admin）完成路由变更后调用，网关收到请求后重新从数据库
 * 加载全部路由定义。该接口仅限内网/管理网络访问，避免被外部触发。
 */
@RestController
@RequestMapping("/gateway/routes")
class GatewayRouteRefreshController(
    private val eventPublisher: ApplicationEventPublisher
) {

    @PostMapping("/refresh")
    fun refresh(): ResponseEntity<Map<String, Any>> {
        eventPublisher.publishEvent(RefreshRoutesEvent(this))
        return ResponseEntity.ok(mapOf("success" to true, "message" to "路由已刷新"))
    }
}
