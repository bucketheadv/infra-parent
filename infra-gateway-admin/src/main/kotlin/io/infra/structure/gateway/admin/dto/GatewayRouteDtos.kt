package io.infra.structure.gateway.admin.dto

import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern

/** 保存路由的请求体（新建与更新共用，通过是否携带 id 区分）。 */
data class SaveRouteRequest(
    /** 路由主键；更新时必填。 */
    var id: Long? = null,
    /** 路由唯一标识，仅允许字母、数字、下划线、中划线。 */
    @field:NotBlank(message = "路由 ID 不能为空")
    @field:Pattern(regexp = "^[A-Za-z0-9_-]+$", message = "路由 ID 仅允许字母、数字、下划线、中划线")
    var routeId: String = "",
    /** 路由展示名称（为空时默认回退为 routeId）。 */
    var routeName: String = "",
    /** 所属后端服务。 */
    var serviceId: Long? = null,
    /**
     * 请求匹配条件。每一项都使用统一的 type + params 结构；由服务端转换为
     * Spring Cloud Gateway 的 PredicateDefinition。
     */
    @field:Valid
    var predicateRules: List<GatewayRuleRequest> = emptyList(),
    /**
     * 请求处理规则。每一项都使用统一的 type + params 结构；由服务端转换为
     * Spring Cloud Gateway 的 FilterDefinition。
     */
    @field:Valid
    var filterRules: List<GatewayRuleRequest> = emptyList(),
    /** 绑定的插件编码列表。 */
    var pluginCodes: List<String> = emptyList(),
    /** 转发超时时间（毫秒）。 */
    @field:Min(value = 100, message = "超时时间不能小于 100 毫秒")
    @field:Max(value = 300000, message = "超时时间不能大于 300000 毫秒")
    var timeoutMs: Int = 3000,
    /** 失败重试次数。 */
    @field:Min(value = 0, message = "重试次数不能为负数")
    @field:Max(value = 10, message = "重试次数不能超过 10 次")
    var retries: Int = 0,
    /** 路由优先级。 */
    var order: Int = 0,
    /** 是否启用。 */
    var enabled: Boolean = true
)

/** 网关规则的统一输入结构。 */
data class GatewayRuleRequest(
    /** 规则类型，例如 Path、StripPrefix。 */
    @field:NotBlank(message = "规则类型不能为空")
    var type: String = "",
    /** 规则参数；参数名和值均由规则类型决定。 */
    var params: Map<String, String> = emptyMap()
)

/** 管理 API 和编辑页使用的路由视图，避免暴露数据库中的框架定义 JSON。 */
data class GatewayRouteView(
    var id: Long? = null,
    var routeId: String = "",
    var routeName: String = "",
    var serviceId: Long? = null,
    var serviceKey: String = "",
    var serviceName: String = "",
    var uri: String = "",
    var predicateRules: List<GatewayRuleRequest> = emptyList(),
    var filterRules: List<GatewayRuleRequest> = emptyList(),
    var pluginCodes: List<String> = emptyList(),
    var timeoutMs: Int = 3000,
    var retries: Int = 0,
    var order: Int = 0,
    var enabled: Boolean = true
)

/** 保存后端服务的请求体。 */
data class SaveGatewayBackendServiceRequest(
    var id: Long? = null,
    @field:NotBlank(message = "服务标识不能为空")
    @field:Pattern(regexp = "^[A-Za-z0-9_-]+$", message = "服务标识仅允许字母、数字、下划线、中划线")
    var serviceKey: String = "",
    @field:NotBlank(message = "服务名称不能为空")
    var serviceName: String = "",
    @field:NotBlank(message = "目标地址不能为空")
    var uri: String = "",
    var protocol: String = "HTTP/1.1",
    var lbStrategy: String = "WRR",
    var discoveryType: String = "STATIC",
    var healthCheckEnabled: Boolean = true,
    var healthCheckPath: String = "/actuator/health",
    @field:Min(value = 1, message = "探活间隔不能小于 1 秒")
    @field:Max(value = 300, message = "探活间隔不能大于 300 秒")
    var healthCheckIntervalSec: Int = 5,
    @field:Min(value = 1, message = "连续失败阈值不能小于 1")
    @field:Max(value = 20, message = "连续失败阈值不能大于 20")
    var healthCheckThreshold: Int = 3
)

/** 后端服务管理视图。 */
data class GatewayBackendServiceView(
    var id: Long? = null,
    var serviceKey: String = "",
    var serviceName: String = "",
    var uri: String = "",
    var protocol: String = "HTTP/1.1",
    var lbStrategy: String = "WRR",
    var discoveryType: String = "STATIC",
    var healthCheckEnabled: Boolean = true,
    var healthCheckPath: String = "/actuator/health",
    var healthCheckIntervalSec: Int = 5,
    var healthCheckThreshold: Int = 3,
    var routeCount: Int = 0,
    var targets: List<GatewayUpstreamTargetView> = emptyList()
)

/** 切换路由启停状态的请求体，仅包含目标状态。 */
data class ToggleRouteRequest(
    /** 目标状态：true 启用，false 停用。 */
    var enabled: Boolean = true
)
