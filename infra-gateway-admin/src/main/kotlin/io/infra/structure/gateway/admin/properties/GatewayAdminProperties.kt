package io.infra.structure.gateway.admin.properties

import org.springframework.boot.context.properties.ConfigurationProperties

/** 网关管理后台配置：指定被管理的网关地址，用于路由变更后触发刷新。 */
@ConfigurationProperties(prefix = "infra.gateway.admin")
data class GatewayAdminProperties(
    /** 被管理网关的基地址，例如 http://127.0.0.1:19080。 */
    var gatewayBaseUrl: String = "http://127.0.0.1:19080",
    /** 刷新路由的超时时间，单位为毫秒。 */
    var refreshTimeoutMillis: Long = 3000
)
