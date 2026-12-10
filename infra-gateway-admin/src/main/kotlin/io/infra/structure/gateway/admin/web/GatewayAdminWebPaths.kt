package io.infra.structure.gateway.admin.web

/** 网关管理后台页面与 API 路径。 */
object GatewayAdminWebPaths {

    /** 页面根路径（路由列表）。 */
    const val ROOT = "/"

    /** 路由管理页。 */
    const val ROUTES = "/routes"

    /** 路由编辑页。 */
    const val ROUTE_EDIT = "/routes/edit"

    /** 后端服务管理页。 */
    const val SERVICES = "/services"

    /** 后端服务编辑页。 */
    const val SERVICE_EDIT = "/services/edit"

    /** 管理 REST API 根路径。 */
    const val API_ROOT = "/api/gateway"

    /** 路由列表。 */
    const val API_ROUTES = "/routes"

    /** 单条路由。 */
    const val API_ROUTE_BY_ID = "/routes/{id}"

    /** 后端服务列表。 */
    const val API_SERVICES = "/services"

    /** 单个后端服务。 */
    const val API_SERVICE_BY_ID = "/services/{id}"

    /** 后端服务上游实例节点。 */
    const val API_SERVICE_TARGETS = "/services/{id}/targets"

    /** 单个上游实例节点。 */
    const val API_SERVICE_TARGET_BY_ID = "/services/{id}/targets/{targetId}"

    /** 调整单个节点权重。 */
    const val API_SERVICE_TARGET_WEIGHT = "/services/{id}/targets/{targetId}/weight"

    /** 切换单个节点健康状态（演练摘除/恢复）。 */
    const val API_SERVICE_TARGET_HEALTH = "/services/{id}/targets/{targetId}/health"

    /** 触发服务下全量实例主动探活。 */
    const val API_SERVICE_TARGETS_PROBE = "/services/{id}/targets/probe"

    /** 路由启停切换。 */
    const val API_ROUTE_TOGGLE = "/routes/{id}/toggle"

    /** 监控总览。 */
    const val API_OVERVIEW = "/overview"

    /** 实时访问日志。 */
    const val API_LOGS = "/logs"

    /** 流量治理策略。 */
    const val API_TRAFFIC_POLICIES = "/traffic-policies"

    /** 指定服务的流量治理策略。 */
    const val API_TRAFFIC_POLICY_BY_SERVICE = "/traffic-policies/{serviceId}"

    /** 插件市场列表。 */
    const val API_PLUGINS = "/plugins"

    /** 单个插件配置。 */
    const val API_PLUGIN_BY_CODE = "/plugins/{code}"

    /** 安全中心：TLS 证书。 */
    const val API_CERTS = "/security/certs"
    const val API_CERT_BY_ID = "/security/certs/{id}"
    const val API_CERT_MTLS = "/security/certs/{id}/mtls"
    const val API_CERT_RENEW = "/security/certs/{id}/renew"

    /** 安全中心：API 消费者。 */
    const val API_CONSUMERS = "/security/consumers"
    const val API_CONSUMER_BY_ID = "/security/consumers/{id}"
    const val API_CONSUMER_ROTATE = "/security/consumers/{id}/rotate"

    /** 安全中心：IP 黑白名单。 */
    const val API_IP_RULES = "/security/ip-rules"
    const val API_IP_RULE_BY_ID = "/security/ip-rules/{id}"

    /** 在线沙箱决策演算。 */
    const val API_SANDBOX_SIMULATE = "/sandbox/simulate"

    /** 版本发布、待发布列表与回滚中心。 */
    const val API_RELEASES = "/releases"
    const val API_RELEASES_PENDING = "/releases/pending"
    const val API_RELEASES_PUBLISH = "/releases/publish"
    const val API_RELEASES_ROLLBACK = "/releases/{revision}/rollback"
}
