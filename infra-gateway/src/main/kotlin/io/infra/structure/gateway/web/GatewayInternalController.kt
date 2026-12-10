package io.infra.structure.gateway.web

import io.infra.structure.gateway.observability.GatewayMetricsCollector
import io.infra.structure.gateway.observability.InternalAccessLogDto
import io.infra.structure.gateway.observability.InternalMetricsSnapshotDto
import io.infra.structure.gateway.runtime.GatewayRuntimeConfigManager
import org.springframework.cloud.gateway.event.RefreshRoutesEvent
import org.springframework.context.ApplicationEventPublisher
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * 数据面内部治理同步与实时观测端点（仅限控制面内网调用）。
 */
@RestController
@RequestMapping("/gateway/internal")
class GatewayInternalController(
    private val runtimeConfigManager: GatewayRuntimeConfigManager,
    private val metricsCollector: GatewayMetricsCollector,
    private val eventPublisher: ApplicationEventPublisher
) {

    /** 全量热重载路由与全部治理策略快照。 */
    @PostMapping("/reload")
    fun reload(@RequestParam(required = false) revision: Int?): ResponseEntity<Map<String, Any>> {
        val snapshot = runtimeConfigManager.reload(revision)
        eventPublisher.publishEvent(RefreshRoutesEvent(this))
        return ResponseEntity.ok(
            mapOf(
                "success" to true,
                "revision" to snapshot.revision,
                "active_routes" to snapshot.routesById.size,
                "message" to "数据面配置与路由已热重载"
            )
        )
    }

    /** 拉取数据面实时指标快照。 */
    @GetMapping("/metrics")
    fun metrics(@RequestParam(defaultValue = "1h") range: String): InternalMetricsSnapshotDto {
        val snap = runtimeConfigManager.currentSnapshot()
        return metricsCollector.snapshotMetrics(
            activeRoutes = snap.routesById.size,
            revision = snap.revision
        )
    }

    /** 拉取数据面最近访问日志及阶段耗时 Spans。 */
    @GetMapping("/logs")
    fun logs(
        @RequestParam(required = false) status: String?,
        @RequestParam(required = false) keyword: String?,
        @RequestParam(defaultValue = "80") limit: Int
    ): List<InternalAccessLogDto> = metricsCollector.queryLogs(status, keyword, limit)

    /** 数据面健康摘要。 */
    @GetMapping("/health")
    fun health(): Map<String, Any> {
        val snap = runtimeConfigManager.currentSnapshot()
        return mapOf(
            "status" to "UP",
            "revision" to snap.revision,
            "active_routes" to snap.routesById.size
        )
    }
}
