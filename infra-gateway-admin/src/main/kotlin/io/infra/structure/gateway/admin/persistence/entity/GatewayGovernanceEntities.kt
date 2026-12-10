package io.infra.structure.gateway.admin.persistence.entity

import com.mybatisflex.annotation.Id
import com.mybatisflex.annotation.KeyType
import com.mybatisflex.annotation.Table

/** 后端服务下的上游实例节点表映射。 */
@Table("infra_gateway_upstream_target")
data class GatewayUpstreamTargetEntity(
    /** 实例主键。 */
    @Id(keyType = KeyType.Auto)
    var id: Long? = null,
    /** 所属后端服务主键。 */
    var serviceId: Long = 0L,
    /** 上游节点地址（如 10.30.12.101:8080 或 https://llm.internal:443）。 */
    var address: String = "",
    /** 实例版本标签（用于灰度与流量染色，如 v1.14、v2-canary）。 */
    var versionTag: String = "v1",
    /** 流量权重（0-100）。 */
    var weight: Int = 100,
    /** 当前健康状态。 */
    var healthy: Boolean = true,
    /** 是否人工摘除/处于故障演练状态。 */
    var manualDown: Boolean = false,
    /** 最近一次探活延迟（毫秒）。 */
    var lastLatencyMs: Int = 0,
    /** 创建时间戳（毫秒）。 */
    var createTime: Long? = null,
    /** 更新时间戳（毫秒）。 */
    var updateTime: Long? = null
)

/** 灰度分流、影子镜像与自适应熔断策略表映射。 */
@Table("infra_gateway_traffic_policy")
data class GatewayTrafficPolicyEntity(
    /** 策略主键。 */
    @Id(keyType = KeyType.Auto)
    var id: Long? = null,
    /** 所属后端服务主键（一服务一策略）。 */
    var serviceId: Long = 0L,
    /** 稳定版本标签。 */
    var stableVersion: String = "v1",
    /** 灰度版本标签。 */
    var canaryVersion: String = "v2-canary",
    /** 金丝雀灰度流量比例（0-100）。 */
    var canaryWeight: Int = 0,
    /** 是否开启请求头染色直达灰度。 */
    var headerEnabled: Boolean = false,
    /** 染色请求头名。 */
    var headerKey: String = "X-Canary",
    /** 染色请求头匹配值。 */
    var headerValue: String = "beta",
    /** 是否开启影子流量镜像。 */
    var mirrorEnabled: Boolean = false,
    /** 影子镜像采样百分比（0-100）。 */
    var mirrorRatio: Int = 0,
    /** 镜像目标地址。 */
    var mirrorTarget: String = "",
    /** 是否启用自适应熔断降级。 */
    var cbEnabled: Boolean = true,
    /** 触发熔断的错误率阈值（百分比）。 */
    var cbErrorPct: Int = 5,
    /** 触发熔断的最小请求样本数。 */
    var cbMinRequests: Int = 100,
    /** 熔断持续时长（秒）。 */
    var cbBreakSec: Int = 30,
    /** 创建时间戳（毫秒）。 */
    var createTime: Long? = null,
    /** 更新时间戳（毫秒）。 */
    var updateTime: Long? = null
)

/** 网关插件市场配置表映射。 */
@Table("infra_gateway_plugin")
data class GatewayPluginEntity(
    /** 插件主键。 */
    @Id(keyType = KeyType.Auto)
    var id: Long? = null,
    /** 插件唯一编码。 */
    var pluginCode: String = "",
    /** 插件展示名称。 */
    var pluginName: String = "",
    /** 插件分类：traffic/auth/security/transform/observability/ai。 */
    var category: String = "traffic",
    /** 功能说明。 */
    var description: String = "",
    /** 作用域标签。 */
    var scopeLabel: String = "全局默认",
    /** 是否启用。 */
    var enabled: Boolean = true,
    /** 插件配置 JSON 对象。 */
    var configJson: String = "{}",
    /** 创建时间戳（毫秒）。 */
    var createTime: Long? = null,
    /** 更新时间戳（毫秒）。 */
    var updateTime: Long? = null
)

/** 网关 TLS 证书表映射。 */
@Table("infra_gateway_tls_cert")
data class GatewayTlsCertEntity(
    /** 证书主键。 */
    @Id(keyType = KeyType.Auto)
    var id: Long? = null,
    /** 绑定域名。 */
    var domain: String = "",
    /** 签发机构。 */
    var issuer: String = "Let's Encrypt ACME",
    /** 协议版本。 */
    var tlsVersion: String = "TLS 1.3",
    /** 是否强制双向认证 mTLS。 */
    var mtlsEnabled: Boolean = false,
    /** 证书 PEM 原文（可选）。 */
    var certPem: String? = null,
    /** 私钥 PEM 原文（仅服务端保管）。 */
    var keyPem: String? = null,
    /** 过期时间戳（毫秒）。 */
    var notAfterTime: Long = 0L,
    /** 证书总有效天数。 */
    var validityDays: Int = 90,
    /** 创建时间戳（毫秒）。 */
    var createTime: Long? = null,
    /** 更新时间戳（毫秒）。 */
    var updateTime: Long? = null
)

/** 网关 API 消费者凭证表映射。 */
@Table("infra_gateway_consumer")
data class GatewayConsumerEntity(
    /** 消费者主键。 */
    @Id(keyType = KeyType.Auto)
    var id: Long? = null,
    /** 消费者应用名称。 */
    var consumerName: String = "",
    /** 配额等级：Enterprise/Pro/Standard。 */
    var tier: String = "Standard",
    /** 消费者 API Key。 */
    var apiKey: String = "",
    /** 每分钟请求配额。 */
    var rpmLimit: Int = 3000,
    /** ACL 权限组 JSON 数组。 */
    var aclGroupsJson: String = "[]",
    /** 是否启用。 */
    var enabled: Boolean = true,
    /** 创建时间戳（毫秒）。 */
    var createTime: Long? = null,
    /** 更新时间戳（毫秒）。 */
    var updateTime: Long? = null
)

/** 网关 IP 黑白名单规则表映射。 */
@Table("infra_gateway_ip_rule")
data class GatewayIpRuleEntity(
    /** 规则主键。 */
    @Id(keyType = KeyType.Auto)
    var id: Long? = null,
    /** IP 或 CIDR 网段。 */
    var cidr: String = "",
    /** 动作：ALLOW / DENY。 */
    var action: String = "DENY",
    /** 规则说明。 */
    var reason: String = "",
    /** 累计命中次数。 */
    var hitCount: Long = 0L,
    /** 创建时间戳（毫秒）。 */
    var createTime: Long? = null,
    /** 更新时间戳（毫秒）。 */
    var updateTime: Long? = null
)

/** 网关配置版本发布快照表映射。 */
@Table("infra_gateway_release")
data class GatewayReleaseEntity(
    /** 发布主键。 */
    @Id(keyType = KeyType.Auto)
    var id: Long? = null,
    /** 递增版本号。 */
    var revision: Int = 1,
    /** 发布人。 */
    var operator: String = "admin",
    /** 变更摘要。 */
    var summary: String = "",
    /** 变更条目数。 */
    var changeCount: Int = 0,
    /** 完整配置快照 JSON。 */
    var snapshotJson: String = "{}",
    /** 发布时间戳（毫秒）。 */
    var createTime: Long? = null
)
