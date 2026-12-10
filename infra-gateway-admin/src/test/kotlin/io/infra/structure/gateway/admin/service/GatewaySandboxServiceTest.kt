package io.infra.structure.gateway.admin.service

import io.infra.structure.gateway.admin.dto.GatewayBackendServiceView
import io.infra.structure.gateway.admin.dto.GatewayConsumerView
import io.infra.structure.gateway.admin.dto.GatewayIpRuleView
import io.infra.structure.gateway.admin.dto.GatewayPluginView
import io.infra.structure.gateway.admin.dto.GatewayRouteView
import io.infra.structure.gateway.admin.dto.GatewayRuleRequest
import io.infra.structure.gateway.admin.dto.GatewaySandboxRequest
import io.infra.structure.gateway.admin.dto.GatewayTrafficPolicyView
import io.infra.structure.gateway.admin.dto.GatewayUpstreamTargetView
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class GatewaySandboxServiceTest {

    private lateinit var routeService: GatewayRouteService
    private lateinit var backendServiceService: GatewayBackendServiceService
    private lateinit var trafficPolicyService: GatewayTrafficPolicyService
    private lateinit var pluginService: GatewayPluginService
    private lateinit var securityService: GatewaySecurityService
    private lateinit var dataPlaneClient: GatewayDataPlaneClient
    private lateinit var sandboxService: GatewaySandboxService

    @BeforeEach
    fun setUp() {
        routeService = mock(GatewayRouteService::class.java)
        backendServiceService = mock(GatewayBackendServiceService::class.java)
        trafficPolicyService = mock(GatewayTrafficPolicyService::class.java)
        pluginService = mock(GatewayPluginService::class.java)
        securityService = mock(GatewaySecurityService::class.java)
        dataPlaneClient = mock(GatewayDataPlaneClient::class.java)

        sandboxService = GatewaySandboxService(
            routeService = routeService,
            backendServiceService = backendServiceService,
            trafficPolicyService = trafficPolicyService,
            pluginService = pluginService,
            securityService = securityService,
            dataPlaneClient = dataPlaneClient
        )

        `when`(pluginService.listViews()).thenReturn(
            listOf(
                GatewayPluginView(pluginCode = "waf-protect", enabled = true, config = mapOf("mode" to "block")),
                GatewayPluginView(pluginCode = "jwt-auth", enabled = true, config = mapOf("header" to "Authorization")),
                GatewayPluginView(pluginCode = "api-key", enabled = true, config = mapOf("keyHeader" to "X-API-Key")),
                GatewayPluginView(pluginCode = "rate-limit", enabled = true, scopeLabel = "全局默认", config = mapOf("qps" to 8000))
            )
        )
        `when`(securityService.listIpRules()).thenReturn(
            listOf(
                GatewayIpRuleView(id = 1L, cidr = "185.220.101.0/24", action = "DENY", reason = "恶意扫描")
            )
        )
        `when`(securityService.listConsumers()).thenReturn(
            listOf(
                GatewayConsumerView(id = 1L, consumerName = "mobile-app", tier = "Enterprise", apiKey = "agw_live_123456", rpmLimit = 60000, enabled = true)
            )
        )
        `when`(routeService.listViews()).thenReturn(
            listOf(
                GatewayRouteView(
                    id = 10L,
                    routeId = "rt-order-api",
                    routeName = "订单核心 API",
                    serviceId = 100L,
                    serviceKey = "order-service",
                    serviceName = "订单服务",
                    uri = "http://10.30.12.101:8080",
                    predicateRules = listOf(
                        GatewayRuleRequest("Host", mapOf("patterns" to "api.aegisgw.io")),
                        GatewayRuleRequest("Path", mapOf("patterns" to "/v1/orders/**")),
                        GatewayRuleRequest("Method", mapOf("methods" to "GET,POST"))
                    ),
                    filterRules = listOf(
                        GatewayRuleRequest("StripPrefix", mapOf("parts" to "1"))
                    ),
                    pluginCodes = listOf("jwt-auth", "rate-limit"),
                    order = 1,
                    enabled = true
                )
            )
        )
        `when`(backendServiceService.getView(100L)).thenReturn(
            GatewayBackendServiceView(
                id = 100L,
                serviceKey = "order-service",
                serviceName = "订单服务",
                uri = "http://10.30.12.101:8080",
                lbStrategy = "WRR",
                targets = listOf(
                    GatewayUpstreamTargetView(id = 1L, serviceId = 100L, address = "10.30.12.101:8080", versionTag = "v1.14", weight = 80, healthy = true),
                    GatewayUpstreamTargetView(id = 2L, serviceId = 100L, address = "10.30.12.201:8080", versionTag = "v2-canary", weight = 20, healthy = true)
                )
            )
        )
        `when`(trafficPolicyService.getByServiceId(100L)).thenReturn(
            GatewayTrafficPolicyView(
                serviceId = 100L,
                stableVersion = "v1.14",
                canaryVersion = "v2-canary",
                canaryWeight = 20,
                headerEnabled = true,
                headerKey = "X-Canary",
                headerValue = "beta",
                mirrorEnabled = true,
                mirrorRatio = 15,
                mirrorTarget = "http://shadow-order:8080"
            )
        )
    }

    @Test
    fun `ip blacklist blocks request with 403`() {
        val result = sandboxService.simulate(
            GatewaySandboxRequest(
                method = "GET",
                host = "api.aegisgw.io",
                path = "/v1/orders/123",
                clientIp = "185.220.101.88"
            )
        )
        assertFalse(result.matched)
        assertEquals(403, result.status)
    }

    @Test
    fun `waf blocks sqli payload with 403`() {
        val result = sandboxService.simulate(
            GatewaySandboxRequest(
                method = "GET",
                host = "api.aegisgw.io",
                path = "/v1/orders?id=1' OR '1'='1",
                clientIp = "10.0.0.12"
            )
        )
        assertEquals(403, result.status)
        assertTrue(result.responseSummary.contains("WAF"))
    }

    @Test
    fun `missing jwt returns 401 on protected route`() {
        val result = sandboxService.simulate(
            GatewaySandboxRequest(
                method = "GET",
                host = "api.aegisgw.io",
                path = "/v1/orders/999",
                clientIp = "10.0.0.12"
            )
        )
        assertTrue(result.matched)
        assertEquals(401, result.status)
    }

    @Test
    fun `canary header routes to canary target with path rewrite and mirror`() {
        val result = sandboxService.simulate(
            GatewaySandboxRequest(
                method = "GET",
                host = "api.aegisgw.io",
                path = "/v1/orders/999",
                clientIp = "10.0.0.12",
                headers = mapOf(
                    "Authorization" to "Bearer eyJhbGciOiJSUzI1NiJ9.payload.sig",
                    "X-Canary" to "beta"
                )
            )
        )
        assertTrue(result.matched)
        assertEquals(200, result.status)
        assertTrue(result.canaryHit)
        assertEquals("/orders/999", result.rewrittenPath)
        assertTrue(result.targetUri.contains("v2-canary"))
        assertEquals("http://shadow-order:8080", result.mirrorTarget)
    }

    @Test
    fun `cidr matcher validates ipv4 subnet accurately`() {
        assertTrue(sandboxService.cidrContains("10.24.0.0/16", "10.24.88.1"))
        assertFalse(sandboxService.cidrContains("10.24.0.0/16", "10.25.0.1"))
        assertTrue(sandboxService.cidrContains("192.168.1.9", "192.168.1.9"))
    }
}
