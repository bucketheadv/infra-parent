package io.infra.structure.gateway.admin.service

import io.infra.structure.gateway.admin.dto.GatewayAccessLogView
import io.infra.structure.gateway.admin.dto.GatewayNodeStatusView
import io.infra.structure.gateway.admin.dto.GatewayOverviewView
import io.infra.structure.gateway.admin.properties.GatewayAdminProperties
import org.springframework.stereotype.Service

/** 监控总览与实时日志聚合服务。 */
@Service
class GatewayObservabilityService(
    private val dataPlaneClient: GatewayDataPlaneClient,
    private val routeService: GatewayRouteService,
    private val backendServiceService: GatewayBackendServiceService,
    private val pluginService: GatewayPluginService,
    private val securityService: GatewaySecurityService,
    private val releaseService: GatewayReleaseService,
    private val properties: GatewayAdminProperties
) {

    /** 汇总控制面配置元数据与数据面实时流量指标。 */
    fun getOverview(range: String): GatewayOverviewView {
        val normalizedRange = if (range in ALLOWED_RANGES) range else "1h"
        val metrics = dataPlaneClient.fetchMetrics(normalizedRange)
        val routes = routeService.list()
        val services = backendServiceService.listViews()
        val plugins = pluginService.listViews()
        val certs = securityService.listCerts()

        val allTargets = services.flatMap { it.targets }
        val healthyTargets = allTargets.count { it.healthy }
        val enabledRoutes = routes.count { it.enabled }
        val currentRev = releaseService.currentRevision()
        val online = metrics != null

        val node = GatewayNodeStatusView(
            nodeId = "infra-gateway-primary",
            endpoint = properties.gatewayBaseUrl,
            healthy = online,
            qps = metrics?.totalQps ?: 0L,
            uptimeSec = metrics?.uptimeSec ?: 0L,
            activeRoutes = metrics?.activeRoutes ?: enabledRoutes,
            revision = metrics?.revision?.takeIf { it > 0 } ?: currentRev
        )

        return GatewayOverviewView(
            gatewayOnline = online,
            gatewayBaseUrl = properties.gatewayBaseUrl,
            currentRevision = currentRev,
            pendingChangeCount = releaseService.listPendingChanges().size,
            totalQps = metrics?.totalQps ?: 0L,
            p99Ms = metrics?.p99Ms ?: 0L,
            p50Ms = metrics?.p50Ms ?: 0L,
            errorRate = metrics?.errorRate ?: 0.0,
            wafBlockedCount = metrics?.wafBlockedCount ?: 0L,
            rateLimitedCount = metrics?.rateLimitedCount ?: 0L,
            status2xxCount = metrics?.status2xxCount ?: 0L,
            status4xxCount = metrics?.status4xxCount ?: 0L,
            status5xxCount = metrics?.status5xxCount ?: 0L,
            totalRoutes = routes.size,
            enabledRoutes = enabledRoutes,
            enabledPlugins = plugins.count { it.enabled },
            healthyTargets = healthyTargets,
            totalTargets = allTargets.size,
            expiringCerts = certs.count { it.remainingDays <= 30L },
            nodes = listOf(node),
            series = metrics?.series.orEmpty(),
            routeMetrics = metrics?.routeMetrics.orEmpty()
        )
    }

    /** 拉取数据面最近访问日志（按状态码分组和关键词筛选）。 */
    fun listLogs(statusGroup: String?, keyword: String?, limit: Int): List<GatewayAccessLogView> =
        dataPlaneClient.fetchLogs(statusGroup, keyword, limit)

    private companion object {
        val ALLOWED_RANGES = setOf("15m", "1h", "6h", "24h")
    }
}
