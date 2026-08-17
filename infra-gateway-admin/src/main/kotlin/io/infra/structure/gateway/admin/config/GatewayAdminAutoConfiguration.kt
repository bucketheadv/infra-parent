package io.infra.structure.gateway.admin.config

import io.infra.structure.gateway.admin.properties.GatewayAdminProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration

/** 网关管理后台配置装配。 */
@Configuration
@EnableConfigurationProperties(GatewayAdminProperties::class)
class GatewayAdminAutoConfiguration
