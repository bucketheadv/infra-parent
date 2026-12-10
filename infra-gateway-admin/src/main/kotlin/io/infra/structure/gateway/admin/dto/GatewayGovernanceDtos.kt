package io.infra.structure.gateway.admin.dto

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank

/** 上游实例节点视图。 */
data class GatewayUpstreamTargetView(
    var id: Long? = null,
    var serviceId: Long = 0L,
    var address: String = "",
    var versionTag: String = "v1",
    var weight: Int = 100,
    var healthy: Boolean = true,
    var manualDown: Boolean = false,
    var lastLatencyMs: Int = 0
)

/** 新增或更新上游实例节点请求体。 */
data class SaveUpstreamTargetRequest(
    var id: Long? = null,
    @field:NotBlank(message = "节点地址不能为空")
    var address: String = "",
    @field:NotBlank(message = "版本标签不能为空")
    var versionTag: String = "v1",
    @field:Min(value = 0, message = "权重不能小于 0")
    @field:Max(value = 100, message = "权重不能大于 100")
    var weight: Int = 100
)

/** 快捷调整节点权重请求体。 */
data class UpdateTargetWeightRequest(
    @field:Min(value = 0, message = "权重不能小于 0")
    @field:Max(value = 100, message = "权重不能大于 100")
    var weight: Int = 100
)

/** 节点故障演练/恢复状态切换请求体。 */
data class ToggleTargetHealthRequest(
    var healthy: Boolean = true
)

/** 灰度与流量治理策略视图。 */
data class GatewayTrafficPolicyView(
    var id: Long? = null,
    var serviceId: Long = 0L,
    var serviceKey: String = "",
    var serviceName: String = "",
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

/** 保存灰度与流量治理策略请求体。 */
data class SaveTrafficPolicyRequest(
    var serviceId: Long = 0L,
    @field:NotBlank(message = "稳定版本标签不能为空")
    var stableVersion: String = "v1",
    @field:NotBlank(message = "灰度版本标签不能为空")
    var canaryVersion: String = "v2-canary",
    @field:Min(value = 0, message = "灰度权重范围为 0-100")
    @field:Max(value = 100, message = "灰度权重范围为 0-100")
    var canaryWeight: Int = 0,
    var headerEnabled: Boolean = false,
    var headerKey: String = "X-Canary",
    var headerValue: String = "beta",
    var mirrorEnabled: Boolean = false,
    @field:Min(value = 0, message = "镜像比例范围为 0-100")
    @field:Max(value = 100, message = "镜像比例范围为 0-100")
    var mirrorRatio: Int = 0,
    var mirrorTarget: String = "",
    var cbEnabled: Boolean = true,
    @field:Min(value = 1, message = "熔断错误率不能小于 1%")
    @field:Max(value = 100, message = "熔断错误率不能大于 100%")
    var cbErrorPct: Int = 5,
    @field:Min(value = 1, message = "最小请求数不能小于 1")
    var cbMinRequests: Int = 100,
    @field:Min(value = 1, message = "熔断持续秒数不能小于 1")
    var cbBreakSec: Int = 30
)

/** 网关插件视图。 */
data class GatewayPluginView(
    var id: Long? = null,
    var pluginCode: String = "",
    var pluginName: String = "",
    var category: String = "traffic",
    var description: String = "",
    var scopeLabel: String = "全局默认",
    var boundRouteCount: Int = 0,
    var enabled: Boolean = true,
    var config: Map<String, Any?> = emptyMap()
)

/** 更新插件开关与参数配置请求体。 */
data class UpdatePluginRequest(
    var enabled: Boolean? = null,
    var config: Map<String, Any?>? = null,
    var scopeLabel: String? = null
)

/** TLS 证书视图（不暴露私钥）。 */
data class GatewayTlsCertView(
    var id: Long? = null,
    var domain: String = "",
    var issuer: String = "",
    var tlsVersion: String = "TLS 1.3",
    var mtlsEnabled: Boolean = false,
    var remainingDays: Long = 0L,
    var validityDays: Int = 90,
    var notAfterTime: Long = 0L,
    var matchedRouteCount: Int = 0
)

/** 创建/上传 TLS 证书请求体。 */
data class SaveTlsCertRequest(
    @field:NotBlank(message = "绑定域名不能为空")
    var domain: String = "",
    var issuer: String = "Let's Encrypt ACME",
    var tlsVersion: String = "TLS 1.3",
    var mtlsEnabled: Boolean = false,
    var certPem: String? = null,
    var keyPem: String? = null,
    @field:Min(value = 1, message = "有效天数必须大于 0")
    @field:Max(value = 3650, message = "有效天数不能超过 3650 天")
    var validityDays: Int = 90
)

/** 切换 mTLS 开关请求体。 */
data class ToggleMtlsRequest(
    var mtlsEnabled: Boolean = false
)

/** API 消费者视图。 */
data class GatewayConsumerView(
    var id: Long? = null,
    var consumerName: String = "",
    var tier: String = "Standard",
    var apiKey: String = "",
    var rpmLimit: Int = 3000,
    var usedPct: Int = 0,
    var aclGroups: List<String> = emptyList(),
    var enabled: Boolean = true
)

/** 新建 API 消费者请求体。 */
data class SaveConsumerRequest(
    @field:NotBlank(message = "消费者标识不能为空")
    var consumerName: String = "",
    var tier: String = "Standard",
    @field:Min(value = 1, message = "RPM 配额必须大于 0")
    var rpmLimit: Int? = null,
    var aclGroups: List<String> = emptyList()
)

/** IP 黑白名单规则视图。 */
data class GatewayIpRuleView(
    var id: Long? = null,
    var cidr: String = "",
    var action: String = "DENY",
    var reason: String = "",
    var hitCount: Long = 0L,
    var createTime: Long? = null
)

/** 新建 IP 黑白名单规则请求体。 */
data class SaveIpRuleRequest(
    @field:NotBlank(message = "CIDR 或 IP 不能为空")
    var cidr: String = "",
    @field:NotBlank(message = "策略动作不能为空")
    var action: String = "DENY",
    var reason: String = ""
)

/** 实时监控时间序列采样点。 */
data class GatewayMetricPointView(
    var label: String = "",
    var timestamp: Long = 0L,
    var qps: Long = 0L,
    var p99Ms: Long = 0L,
    var p50Ms: Long = 0L,
    var errorRate: Double = 0.0
)

/** 单条路由实时流量聚合指标。 */
data class GatewayRouteMetricView(
    var routeId: String = "",
    var qps: Long = 0L,
    var p99Ms: Long = 0L,
    var errorRate: Double = 0.0,
    var totalRequests: Long = 0L
)

/** 网关节点状态视图。 */
data class GatewayNodeStatusView(
    var nodeId: String = "",
    var endpoint: String = "",
    var healthy: Boolean = false,
    var qps: Long = 0L,
    var uptimeSec: Long = 0L,
    var activeRoutes: Int = 0,
    var revision: Int = 0
)

/** 监控总览聚合响应视图。 */
data class GatewayOverviewView(
    var gatewayOnline: Boolean = false,
    var gatewayBaseUrl: String = "",
    var currentRevision: Int = 0,
    var pendingChangeCount: Int = 0,
    var totalQps: Long = 0L,
    var p99Ms: Long = 0L,
    var p50Ms: Long = 0L,
    var errorRate: Double = 0.0,
    var wafBlockedCount: Long = 0L,
    var rateLimitedCount: Long = 0L,
    var status2xxCount: Long = 0L,
    var status4xxCount: Long = 0L,
    var status5xxCount: Long = 0L,
    var totalRoutes: Int = 0,
    var enabledRoutes: Int = 0,
    var enabledPlugins: Int = 0,
    var healthyTargets: Int = 0,
    var totalTargets: Int = 0,
    var expiringCerts: Int = 0,
    var nodes: List<GatewayNodeStatusView> = emptyList(),
    var series: List<GatewayMetricPointView> = emptyList(),
    var routeMetrics: List<GatewayRouteMetricView> = emptyList()
)

/** 请求链路单阶段耗时 Span。 */
data class GatewayAccessSpanView(
    var name: String = "",
    var durationMs: Long = 0L
)

/** 访问日志记录视图。 */
data class GatewayAccessLogView(
    var id: String = "",
    var timestamp: Long = 0L,
    var timeText: String = "",
    var traceId: String = "",
    var method: String = "GET",
    var host: String = "",
    var path: String = "",
    var status: Int = 200,
    var durationMs: Long = 0L,
    var routeId: String = "",
    var upstream: String = "-",
    var clientIp: String = "",
    var consumer: String = "anonymous",
    var spans: List<GatewayAccessSpanView> = emptyList()
)

/** 在线沙箱决策演算请求体。 */
data class GatewaySandboxRequest(
    @field:NotBlank(message = "HTTP 方法不能为空")
    var method: String = "GET",
    var host: String = "",
    @field:NotBlank(message = "请求路径不能为空")
    var path: String = "/",
    var clientIp: String = "127.0.0.1",
    var headers: Map<String, String> = emptyMap(),
    /** 是否向数据面发起真实代理探针（默认 false，使用规则引擎离线决策演算）。 */
    var liveProbe: Boolean = false
)

/** 沙箱单步执行结果。 */
data class GatewaySandboxStepView(
    var stage: String = "",
    var passed: Boolean = true,
    var detail: String = ""
)

/** 在线沙箱决策演算响应视图。 */
data class GatewaySandboxResultView(
    var matched: Boolean = false,
    var status: Int = 200,
    var routeId: String = "",
    var routeName: String = "",
    var serviceName: String = "",
    var targetUri: String = "-",
    var canaryHit: Boolean = false,
    var mirrorTarget: String = "",
    var rewrittenPath: String = "",
    var consumerName: String = "anonymous",
    var durationMs: Long = 0L,
    var steps: List<GatewaySandboxStepView> = emptyList(),
    var responseSummary: String = ""
)

/** 配置待发布变更项视图。 */
data class GatewayPendingChangeView(
    var id: String = "",
    var timeText: String = "",
    var actionType: String = "",
    var resource: String = "",
    var detail: String = ""
)

/** 发布快照历史记录视图。 */
data class GatewayReleaseView(
    var id: Long? = null,
    var revision: Int = 0,
    var operator: String = "",
    var summary: String = "",
    var changeCount: Int = 0,
    var createTime: Long = 0L
)

/** 触发配置发布与热推送请求体。 */
data class PublishReleaseRequest(
    var operator: String = "admin",
    var summary: String = ""
)

/** 配置发布/回滚结果视图。 */
data class GatewayPublishResultView(
    var release: GatewayReleaseView = GatewayReleaseView(),
    var gatewaySynced: Boolean = false,
    var message: String = ""
)
