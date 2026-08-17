package io.infra.structure.gateway

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

/**
 * 基于 Spring Cloud Gateway 的动态路由网关。
 *
 * 路由配置持久化在 MySQL 的 `infra_gateway_route` 表，由管理后台（infra-gateway-admin）维护；
 * 本网关启动时通过自定义 [io.infra.structure.gateway.repository.GatewayRouteDefinitionRepository]
 * 从数据库加载路由，并提供 POST /gateway/routes/refresh 供管理后台在变更后触发刷新。
 */
@SpringBootApplication
class InfraGatewayApplication

/** 启动网关。 */
fun main(args: Array<String>) {
    runApplication<InfraGatewayApplication>(*args)
}
