package io.infra.structure.gateway.runtime

import com.mybatisflex.core.query.QueryWrapper
import io.infra.structure.gateway.persistence.entity.RuntimeBackendServiceEntity
import io.infra.structure.gateway.persistence.entity.RuntimeConsumerEntity
import io.infra.structure.gateway.persistence.entity.RuntimeIpRuleEntity
import io.infra.structure.gateway.persistence.entity.RuntimeTrafficPolicyEntity
import io.infra.structure.gateway.persistence.entity.RuntimeUpstreamTargetEntity
import io.infra.structure.gateway.persistence.mapper.GatewayRouteMapper
import io.infra.structure.gateway.persistence.mapper.RuntimeBackendServiceMapper
import io.infra.structure.gateway.persistence.mapper.RuntimeConsumerMapper
import io.infra.structure.gateway.persistence.mapper.RuntimeIpRuleMapper
import io.infra.structure.gateway.persistence.mapper.RuntimePluginMapper
import io.infra.structure.gateway.persistence.mapper.RuntimeReleaseMapper
import io.infra.structure.gateway.persistence.mapper.RuntimeTrafficPolicyMapper
import io.infra.structure.gateway.persistence.mapper.RuntimeUpstreamTargetMapper
import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.ObjectMapper
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** 路由级运行时元数据。 */
data class RuntimeRouteMeta(
    val routeId: String,
    val serviceId: Long?,
    val uri: String,
    val pluginCodes: Set<String>,
    val timeoutMs: Int
)

/** 插件级运行时配置。 */
data class RuntimePluginConfig(
    val pluginCode: String,
    val scopeLabel: String,
    val enabled: Boolean,
    val config: Map<String, Any?>
)

/** 不可变全量运行快照（无锁读，热替换）。 */
data class GatewayRuntimeSnapshot(
    val revision: Int = 0,
    val routesById: Map<String, RuntimeRouteMeta> = emptyMap(),
    val servicesById: Map<Long, RuntimeBackendServiceEntity> = emptyMap(),
    val targetsByServiceId: Map<Long, List<RuntimeUpstreamTargetEntity>> = emptyMap(),
    val trafficPolicyByServiceId: Map<Long, RuntimeTrafficPolicyEntity> = emptyMap(),
    val pluginsByCode: Map<String, RuntimePluginConfig> = emptyMap(),
    val consumersByApiKey: Map<String, RuntimeConsumerEntity> = emptyMap(),
    val ipRules: List<RuntimeIpRuleEntity> = emptyList()
)

/** 目标上游选择结果。 */
data class SelectedUpstream(
    val targetUrl: String,
    val displayLabel: String,
    val canaryHit: Boolean
)

/**
 * 数据面运行时配置热加载管理器。
 *
 * 将数据库中的路由元数据、多实例上游、灰度策略、插件、消费者与 IP 黑白名单一次性装配为不可变快照，
 * 避免请求热路径上的数据库 I/O 与锁竞争。
 */
@Component
class GatewayRuntimeConfigManager(
    private val routeMapper: GatewayRouteMapper,
    private val serviceMapper: RuntimeBackendServiceMapper,
    private val targetMapper: RuntimeUpstreamTargetMapper,
    private val trafficPolicyMapper: RuntimeTrafficPolicyMapper,
    private val pluginMapper: RuntimePluginMapper,
    private val consumerMapper: RuntimeConsumerMapper,
    private val ipRuleMapper: RuntimeIpRuleMapper,
    private val releaseMapper: RuntimeReleaseMapper,
    private val objectMapper: ObjectMapper
) {

    private val log = LoggerFactory.getLogger(GatewayRuntimeConfigManager::class.java)
    private val snapshotRef = AtomicReference(GatewayRuntimeSnapshot())
    private val rrCounter = AtomicInteger(0)

    @EventListener(ApplicationReadyEvent::class)
    fun onReady() {
        reload(null)
    }

    /** 获取当前生效的不可变快照。 */
    fun currentSnapshot(): GatewayRuntimeSnapshot = snapshotRef.get()

    /** 重新从数据库加载全量治理快照；单张扩展表尚未创建时容错降级。 */
    fun reload(forcedRevision: Int? = null): GatewayRuntimeSnapshot {
        val routes = safeQuery("infra_gateway_route") {
            routeMapper.selectListByQuery(QueryWrapper.create().eq("enabled", true)).orEmpty()
        }
        val services = safeQuery("infra_gateway_backend_service") {
            serviceMapper.selectListByQuery(QueryWrapper.create()).orEmpty()
        }
        val targets = safeQuery("infra_gateway_upstream_target") {
            targetMapper.selectListByQuery(QueryWrapper.create()).orEmpty()
        }
        val policies = safeQuery("infra_gateway_traffic_policy") {
            trafficPolicyMapper.selectListByQuery(QueryWrapper.create()).orEmpty()
        }
        val plugins = safeQuery("infra_gateway_plugin") {
            pluginMapper.selectListByQuery(QueryWrapper.create()).orEmpty()
        }
        val consumers = safeQuery("infra_gateway_consumer") {
            consumerMapper.selectListByQuery(QueryWrapper.create().eq("enabled", true)).orEmpty()
        }
        val ipRules = safeQuery("infra_gateway_ip_rule") {
            ipRuleMapper.selectListByQuery(QueryWrapper.create()).orEmpty()
        }
        val latestRev = forcedRevision ?: safeQuery("infra_gateway_release") {
            releaseMapper.selectListByQuery(QueryWrapper.create().orderByUnSafely("revision desc").limit(1)).orEmpty()
        }.firstOrNull()?.revision ?: snapshotRef.get().revision

        val routeMetaMap = routes.associate { route ->
            val codes = parseStringList(route.pluginCodesJson).toSet()
            route.routeId to RuntimeRouteMeta(
                routeId = route.routeId,
                serviceId = route.serviceId,
                uri = route.uri,
                pluginCodes = codes,
                timeoutMs = route.timeoutMs
            )
        }
        val pluginMap = plugins.associate { plugin ->
            val cfg = parseConfigMap(plugin.configJson)
            plugin.pluginCode to RuntimePluginConfig(
                pluginCode = plugin.pluginCode,
                scopeLabel = plugin.scopeLabel,
                enabled = plugin.enabled,
                config = cfg
            )
        }

        val next = GatewayRuntimeSnapshot(
            revision = latestRev,
            routesById = routeMetaMap,
            servicesById = services.mapNotNull { s -> s.id?.let { it to s } }.toMap(),
            targetsByServiceId = targets.groupBy { it.serviceId },
            trafficPolicyByServiceId = policies.associateBy { it.serviceId },
            pluginsByCode = pluginMap,
            consumersByApiKey = consumers.associateBy { it.apiKey },
            ipRules = ipRules
        )
        snapshotRef.set(next)
        log.info(
            "数据面运行时快照加载完成: rev={}, routes={}, targets={}, plugins={}, ipRules={}",
            next.revision, next.routesById.size, targets.size, next.pluginsByCode.size, next.ipRules.size
        )
        return next
    }

    /** 基于灰度策略与健康实例权重，动态选择本次请求的上游目标节点。 */
    fun selectUpstream(
        serviceId: Long?,
        headers: Map<String, String>
    ): SelectedUpstream? {
        val sid = serviceId ?: return null
        val snap = snapshotRef.get()
        val healthyTargets = snap.targetsByServiceId[sid].orEmpty()
            .filter { it.healthy && !it.manualDown && it.weight > 0 }
        if (healthyTargets.isEmpty()) {
            return null
        }

        val policy = snap.trafficPolicyByServiceId[sid]
        var canaryHit = false
        if (policy != null) {
            if (policy.headerEnabled && policy.headerKey.isNotBlank()) {
                val actual = headers[policy.headerKey.lowercase()]
                if (actual != null && actual.equals(policy.headerValue, ignoreCase = true)) {
                    canaryHit = true
                }
            }
            if (!canaryHit && policy.canaryWeight > 0) {
                val roll = ThreadLocalRandom.current().nextInt(100)
                if (roll < policy.canaryWeight) {
                    canaryHit = true
                }
            }
        }

        val candidates = if (policy != null) {
            val wantedVersion = if (canaryHit) policy.canaryVersion else policy.stableVersion
            val filtered = healthyTargets.filter { target ->
                target.versionTag.equals(wantedVersion, ignoreCase = true) ||
                    (canaryHit && target.versionTag.contains("canary", ignoreCase = true))
            }
            filtered.ifEmpty { healthyTargets }
        } else {
            healthyTargets
        }

        val chosen = pickByWeight(candidates)
        val serviceProtocol = snap.servicesById[sid]?.protocol ?: "HTTP/1.1"
        val scheme = if (serviceProtocol.equals("HTTPS", ignoreCase = true)) "https" else "http"
        val fullUrl = if (chosen.address.startsWith("http://") || chosen.address.startsWith("https://")) {
            chosen.address
        } else {
            "$scheme://${chosen.address}"
        }
        return SelectedUpstream(
            targetUrl = fullUrl,
            displayLabel = "${chosen.address} (${chosen.versionTag})",
            canaryHit = canaryHit
        )
    }

    private fun pickByWeight(targets: List<RuntimeUpstreamTargetEntity>): RuntimeUpstreamTargetEntity {
        val totalWeight = targets.sumOf { it.weight.coerceAtLeast(1) }
        val ticket = Math.floorMod(rrCounter.getAndIncrement(), totalWeight)
        var cursor = 0
        for (target in targets) {
            cursor += target.weight.coerceAtLeast(1)
            if (ticket < cursor) {
                return target
            }
        }
        return targets.first()
    }

    private fun <T> safeQuery(tableName: String, loader: () -> List<T>): List<T> = runCatching(loader)
        .onFailure { error -> log.warn("读取治理表 {} 失败（若未执行 V3 迁移可忽略）: {}", tableName, error.message) }
        .getOrElse { emptyList() }

    private fun parseStringList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            objectMapper.readValue(raw, object : TypeReference<List<String>>() {})
        }.getOrElse { emptyList() }
    }

    private fun parseConfigMap(raw: String?): Map<String, Any?> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            objectMapper.readValue(raw, object : TypeReference<Map<String, Any?>>() {})
        }.getOrElse { emptyMap() }
    }
}
