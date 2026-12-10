package io.infra.structure.gateway.filter

import io.infra.structure.gateway.observability.GatewayMetricsCollector
import io.infra.structure.gateway.observability.InternalAccessSpanDto
import io.infra.structure.gateway.runtime.GatewayRuntimeConfigManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock

class GatewayMetricsAndGovernanceTest {

    @Test
    fun `waf detects sqli xss and traversal while allowing safe path`() {
        val filter = GatewayGovernanceGlobalFilter(
            runtimeConfigManager = mock(GatewayRuntimeConfigManager::class.java),
            metricsCollector = GatewayMetricsCollector()
        )
        assertNotNull(filter.detectWafThreat("/v1/orders?id=1' OR '1'='1", emptyMap()))
        assertNotNull(filter.detectWafThreat("/v1/search?q=<script>alert(1)</script>", emptyMap()))
        assertNotNull(filter.detectWafThreat("/files/../../etc/passwd", emptyMap()))
        assertNull(filter.detectWafThreat("/v1/orders/ORD-1001", mapOf("user-agent" to "curl/8.0")))
    }

    @Test
    fun `rate limiter enforces per second threshold`() {
        val filter = GatewayGovernanceGlobalFilter(
            runtimeConfigManager = mock(GatewayRuntimeConfigManager::class.java),
            metricsCollector = GatewayMetricsCollector()
        )
        assertTrue(filter.allowRate("rt-pay", 2L))
        assertTrue(filter.allowRate("rt-pay", 2L))
        assertFalse(filter.allowRate("rt-pay", 2L))
    }

    @Test
    fun `metrics collector records request status latencies and filters logs`() {
        val collector = GatewayMetricsCollector()
        collector.recordWafBlock()
        collector.recordRateLimitBlock()
        collector.recordIpRuleHit("185.220.101.0/24")
        collector.recordRequest(
            traceId = "4bf92f3577b34da6a3ce929d0e0e4736",
            method = "POST",
            host = "pay.aegisgw.io",
            path = "/v2/payments",
            status = 200,
            durationMs = 42L,
            routeId = "rt-pay",
            upstream = "10.30.20.11:9090",
            clientIp = "10.0.0.1",
            consumer = "mobile-app",
            spans = listOf(InternalAccessSpanDto("WAF 扫描", 2L), InternalAccessSpanDto("上游转发", 40L))
        )
        collector.recordRequest(
            traceId = "99992f3577b34da6a3ce929d0e0e4736",
            method = "GET",
            host = "api.aegisgw.io",
            path = "/v1/orders",
            status = 502,
            durationMs = 1500L,
            routeId = "rt-order",
            upstream = "10.30.12.101:8080",
            clientIp = "10.0.0.2",
            consumer = "anonymous",
            spans = listOf(InternalAccessSpanDto("上游超时", 1500L))
        )

        val snapshot = collector.snapshotMetrics(activeRoutes = 2, revision = 5)
        assertEquals(5, snapshot.revision)
        assertEquals(1L, snapshot.wafBlockedCount)
        assertEquals(1L, snapshot.rateLimitedCount)
        assertEquals(1L, snapshot.status2xxCount)
        assertEquals(1L, snapshot.status5xxCount)
        assertEquals(1L, snapshot.ipRuleHits["185.220.101.0/24"])

        val fiveXxLogs = collector.queryLogs(statusGroup = "5xx", keyword = "orders", limit = 10)
        assertEquals(1, fiveXxLogs.size)
        assertEquals(502, fiveXxLogs.first().status)
    }
}
