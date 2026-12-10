package io.infra.structure.gateway.persistence.entity

import com.mybatisflex.annotation.Id
import com.mybatisflex.annotation.KeyType
import com.mybatisflex.annotation.Table

/** 数据面只读映射：后端服务。 */
@Table("infra_gateway_backend_service")
data class RuntimeBackendServiceEntity(
    @Id(keyType = KeyType.Auto)
    var id: Long? = null,
    var serviceKey: String = "",
    var serviceName: String = "",
    var uri: String = "",
    var protocol: String = "HTTP/1.1",
    var lbStrategy: String = "WRR"
)

/** 数据面只读映射：上游实例节点。 */
@Table("infra_gateway_upstream_target")
data class RuntimeUpstreamTargetEntity(
    @Id(keyType = KeyType.Auto)
    var id: Long? = null,
    var serviceId: Long = 0L,
    var address: String = "",
    var versionTag: String = "v1",
    var weight: Int = 100,
    var healthy: Boolean = true,
    var manualDown: Boolean = false
)

/** 数据面只读映射：流量治理策略。 */
@Table("infra_gateway_traffic_policy")
data class RuntimeTrafficPolicyEntity(
    @Id(keyType = KeyType.Auto)
    var id: Long? = null,
    var serviceId: Long = 0L,
    var stableVersion: String = "v1",
    var canaryVersion: String = "v2-canary",
    var canaryWeight: Int = 0,
    var headerEnabled: Boolean = false,
    var headerKey: String = "X-Canary",
    var headerValue: String = "beta",
    var mirrorEnabled: Boolean = false,
    var mirrorRatio: Int = 0,
    var mirrorTarget: String = "",
    var cbEnabled: Boolean = true,
    var cbErrorPct: Int = 5,
    var cbMinRequests: Int = 100,
    var cbBreakSec: Int = 30
)

/** 数据面只读映射：网关插件配置。 */
@Table("infra_gateway_plugin")
data class RuntimePluginEntity(
    @Id(keyType = KeyType.Auto)
    var id: Long? = null,
    var pluginCode: String = "",
    var scopeLabel: String = "",
    var enabled: Boolean = true,
    var configJson: String = "{}"
)

/** 数据面只读映射：API 消费者凭证。 */
@Table("infra_gateway_consumer")
data class RuntimeConsumerEntity(
    @Id(keyType = KeyType.Auto)
    var id: Long? = null,
    var consumerName: String = "",
    var apiKey: String = "",
    var rpmLimit: Int = 3000,
    var enabled: Boolean = true
)

/** 数据面只读映射：IP 黑白名单规则。 */
@Table("infra_gateway_ip_rule")
data class RuntimeIpRuleEntity(
    @Id(keyType = KeyType.Auto)
    var id: Long? = null,
    var cidr: String = "",
    var action: String = "DENY",
    var reason: String = ""
)

/** 数据面只读映射：最新配置版本。 */
@Table("infra_gateway_release")
data class RuntimeReleaseEntity(
    @Id(keyType = KeyType.Auto)
    var id: Long? = null,
    var revision: Int = 0
)
