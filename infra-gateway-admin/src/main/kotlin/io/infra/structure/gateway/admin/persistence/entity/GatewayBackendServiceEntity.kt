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
    /** 协议类型：HTTP/1.1, HTTP/2, gRPC, HTTPS。 */
    var protocol: String = "HTTP/1.1",
    /** 负载均衡策略：WRR, LEAST_CONN, EWMA, CHASH。 */
    var lbStrategy: String = "WRR",
    /** 服务发现来源：STATIC, K8S, NACOS, CONSUL。 */
    var discoveryType: String = "STATIC",
    /** 是否开启主动健康检查。 */
    var healthCheckEnabled: Boolean = true,
    /** 健康检查探测路径。 */
    var healthCheckPath: String = "/actuator/health",
    /** 探活间隔（秒）。 */
    var healthCheckIntervalSec: Int = 5,
    /** 连续失败判定阈值。 */
    var healthCheckThreshold: Int = 3,
    var createTime: Long? = null,
    var updateTime: Long? = null
)
