package io.infra.structure.gateway.admin.web

import io.infra.structure.gateway.admin.properties.GatewayAdminProperties
import org.springframework.web.bind.annotation.ControllerAdvice
import org.springframework.web.bind.annotation.ModelAttribute

/** 为管理页面注入网关信息，供页面展示与提示。 */
@ControllerAdvice(basePackages = ["io.infra.structure.gateway.admin.web"])
class GatewayAdminPageModelAdvice(
    private val properties: GatewayAdminProperties
) {

    @ModelAttribute("gatewayBaseUrl")
    fun gatewayBaseUrl(): String = properties.gatewayBaseUrl
}
