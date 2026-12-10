package io.infra.structure.gateway.admin.persistence.entity

import com.mybatisflex.annotation.Id
import com.mybatisflex.annotation.KeyType
import com.mybatisflex.annotation.Table

/** 网关路由配置的表映射，与 infra-gateway 共享 `infra_gateway_route` 表。 */
@Table("infra_gateway_route")
data class GatewayRouteEntity(
    /** 路由主键。 */
    @Id(keyType = KeyType.Auto)
    var id: Long? = null,
    /** 所属后端服务。 */
    var serviceId: Long? = null,
    /** 路由唯一标识（对应 Spring Cloud Gateway 的 RouteDefinition.id）。 */
    var routeId: String = "",
    /** 路由展示名称。 */
    var routeName: String = "",
    /** 目标服务地址，例如 lb://order-service 或 http://127.0.0.1:8080。 */
    var uri: String = "",
    /** 路由断言定义 JSON 数组（[{name,args}]）。 */
    var predicatesJson: String = "[]",
    /** 路由过滤器定义 JSON 数组（[{name,args}]）。 */
    var filtersJson: String = "[]",
    /** 转发超时时间（毫秒）。 */
    var timeoutMs: Int = 3000,
    /** 失败重试次数。 */
    var retries: Int = 0,
    /** 绑定的插件编码 JSON 数组。 */
    var pluginCodesJson: String? = "[]",
    /** 路由优先级，数值越小优先级越高。 */
    var order: Int = 0,
    /** 是否启用。 */
    var enabled: Boolean = true,
    /** 创建时间戳，单位为毫秒。 */
    var createTime: Long? = null,
    /** 更新时间戳，单位为毫秒。 */
    var updateTime: Long? = null
)
