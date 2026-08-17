package io.infra.structure.gateway.admin.persistence.entity

import com.mybatisflex.annotation.Id
import com.mybatisflex.annotation.KeyType
import com.mybatisflex.annotation.Table

/** 后端服务的表映射；一项服务可以拥有多条独立的路由规则。 */
@Table("infra_gateway_backend_service")
data class GatewayBackendServiceEntity(
    @Id(keyType = KeyType.Auto)
    var id: Long? = null,
    /** 机器可读的服务标识，例如 order-service。 */
    var serviceKey: String = "",
    /** 管理台展示名称。 */
    var serviceName: String = "",
    /** 目标服务地址，例如 lb://order-service。 */
    var uri: String = "",
    var createTime: Long? = null,
    var updateTime: Long? = null
)
