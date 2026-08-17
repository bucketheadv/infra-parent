package io.infra.structure.gateway.admin

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

/**
 * 网关路由管理后台。
 *
 * 提供路由的增删改查、启停与排序管理，路由配置写入 MySQL 的 `infra_gateway_route` 表；
 * 变更后通过调用网关的刷新接口（POST /gateway/routes/refresh）触发动态生效。
 */
@SpringBootApplication
class InfraGatewayAdminApplication

/** 启动网关管理后台。 */
fun main(args: Array<String>) {
    runApplication<InfraGatewayAdminApplication>(*args)
}
