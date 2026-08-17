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

    /** 路由启停切换。 */
    const val API_ROUTE_TOGGLE = "/routes/{id}/toggle"
}
