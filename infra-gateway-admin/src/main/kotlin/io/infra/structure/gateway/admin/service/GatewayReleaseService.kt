package io.infra.structure.gateway.admin.service

import com.mybatisflex.core.query.QueryWrapper
import io.infra.structure.gateway.admin.dto.GatewayPendingChangeView
import io.infra.structure.gateway.admin.dto.GatewayPublishResultView
import io.infra.structure.gateway.admin.dto.GatewayReleaseView
import io.infra.structure.gateway.admin.dto.PublishReleaseRequest
import io.infra.structure.gateway.admin.persistence.entity.GatewayBackendServiceEntity
import io.infra.structure.gateway.admin.persistence.entity.GatewayConsumerEntity
import io.infra.structure.gateway.admin.persistence.entity.GatewayIpRuleEntity
import io.infra.structure.gateway.admin.persistence.entity.GatewayPluginEntity
import io.infra.structure.gateway.admin.persistence.entity.GatewayReleaseEntity
import io.infra.structure.gateway.admin.persistence.entity.GatewayRouteEntity
import io.infra.structure.gateway.admin.persistence.entity.GatewayTrafficPolicyEntity
import io.infra.structure.gateway.admin.persistence.entity.GatewayUpstreamTargetEntity
import io.infra.structure.gateway.admin.persistence.mapper.GatewayBackendServiceMapper
import io.infra.structure.gateway.admin.persistence.mapper.GatewayConsumerMapper
import io.infra.structure.gateway.admin.persistence.mapper.GatewayIpRuleMapper
import io.infra.structure.gateway.admin.persistence.mapper.GatewayPluginMapper
import io.infra.structure.gateway.admin.persistence.mapper.GatewayReleaseMapper
import io.infra.structure.gateway.admin.persistence.mapper.GatewayRouteMapper
import io.infra.structure.gateway.admin.persistence.mapper.GatewayTrafficPolicyMapper
import io.infra.structure.gateway.admin.persistence.mapper.GatewayUpstreamTargetMapper
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedDeque

/** 全量配置快照载体（用于持久化发布版本与一键回滚）。 */
data class GatewayConfigSnapshot(
    var services: List<GatewayBackendServiceEntity> = emptyList(),
    var targets: List<GatewayUpstreamTargetEntity> = emptyList(),
    var routes: List<GatewayRouteEntity> = emptyList(),
    var trafficPolicies: List<GatewayTrafficPolicyEntity> = emptyList(),
    var plugins: List<GatewayPluginEntity> = emptyList(),
    var consumers: List<GatewayConsumerEntity> = emptyList(),
    var ipRules: List<GatewayIpRuleEntity> = emptyList()
)

/**
 * 网关配置变更审计、版本快照发布与一键回滚服务。
 */
@Service
class GatewayReleaseService(
    private val releaseMapper: GatewayReleaseMapper,
    private val serviceMapper: GatewayBackendServiceMapper,
    private val targetMapper: GatewayUpstreamTargetMapper,
    private val routeMapper: GatewayRouteMapper,
    private val trafficPolicyMapper: GatewayTrafficPolicyMapper,
    private val pluginMapper: GatewayPluginMapper,
    private val consumerMapper: GatewayConsumerMapper,
    private val ipRuleMapper: GatewayIpRuleMapper,
    private val dataPlaneClient: GatewayDataPlaneClient,
    private val transactionTemplate: TransactionTemplate,
    private val objectMapper: ObjectMapper
) {

    private val pendingChanges = ConcurrentLinkedDeque<GatewayPendingChangeView>()

    /** 记录一条待发布的配置变更，供控制面顶栏与发布弹窗审阅。 */
    fun recordChange(actionType: String, resource: String, detail: String) {
        val item = GatewayPendingChangeView(
            id = "chg-${UUID.randomUUID().toString().take(8)}",
            timeText = TIME_FORMATTER.format(Instant.now()),
            actionType = actionType,
            resource = resource,
            detail = detail
        )
        pendingChanges.addFirst(item)
        while (pendingChanges.size > MAX_PENDING_ITEMS) {
            pendingChanges.pollLast()
        }
    }

    /** 查询尚未推送的变更列表。 */
    fun listPendingChanges(): List<GatewayPendingChangeView> = pendingChanges.toList()

    /** 当前最新已发布版本号。 */
    fun currentRevision(): Int = latestRelease()?.revision ?: 0

    /** 查询最近的历史发布记录（按版本号倒序）。 */
    fun listReleases(limit: Int = 30): List<GatewayReleaseView> = releaseMapper.selectListByQuery(
        QueryWrapper.create().orderByUnSafely("revision desc").limit(limit.coerceIn(1, 100))
    ).orEmpty().map(::toView)

    /** 持久化当前配置快照并推送至数据面热生效。 */
    fun publish(request: PublishReleaseRequest): GatewayPublishResultView {
        val saved = persistReleaseSnapshot(
            operator = request.operator.trim().ifEmpty { "admin" },
            summary = request.summary.trim().ifEmpty { buildDefaultSummary() },
            changeCount = pendingChanges.size.coerceAtLeast(1)
        )
        val synced = dataPlaneClient.notifyReload(saved.revision)
        pendingChanges.clear()
        val message = if (synced) {
            "已发布至 rev #${saved.revision} 并同步到数据面"
        } else {
            "已保存快照 rev #${saved.revision}，但数据面当前离线，恢复后将自动加载最新配置"
        }
        return GatewayPublishResultView(
            release = toView(saved),
            gatewaySynced = synced,
            message = message
        )
    }

    /** 按目标版本号回滚全量配置，并生成一条新的审计快照推送至数据面。 */
    fun rollback(targetRevision: Int, operator: String = "admin"): GatewayPublishResultView {
        val target = releaseMapper.selectOneByQuery(QueryWrapper.create().eq("revision", targetRevision))
            ?: throw IllegalArgumentException("发布版本不存在：rev #$targetRevision")
        val snapshot = runCatching {
            objectMapper.readValue(target.snapshotJson, GatewayConfigSnapshot::class.java)
        }.getOrElse { error ->
            throw IllegalArgumentException("无法解析版本 rev #$targetRevision 的快照数据：${error.message}")
        }
        val rollbackRelease = applyRollbackSnapshot(
            targetRevision = targetRevision,
            operator = operator.trim().ifEmpty { "admin" },
            snapshot = snapshot
        )
        val synced = dataPlaneClient.notifyReload(rollbackRelease.revision)
        pendingChanges.clear()
        val message = if (synced) {
            "已回滚至 rev #$targetRevision（生成审计版本 rev #${rollbackRelease.revision}）并同步数据面"
        } else {
            "已回滚至 rev #$targetRevision（生成审计版本 rev #${rollbackRelease.revision}），数据面离线待恢复同步"
        }
        return GatewayPublishResultView(
            release = toView(rollbackRelease),
            gatewaySynced = synced,
            message = message
        )
    }

    private fun persistReleaseSnapshot(operator: String, summary: String, changeCount: Int): GatewayReleaseEntity =
        requireNotNull(transactionTemplate.execute {
            val nextRev = (latestRelease()?.revision ?: 0) + 1
            val snapshot = captureCurrentSnapshot()
            val entity = GatewayReleaseEntity(
                revision = nextRev,
                operator = operator,
                summary = summary,
                changeCount = changeCount,
                snapshotJson = objectMapper.writeValueAsString(snapshot),
                createTime = System.currentTimeMillis()
            )
            releaseMapper.insert(entity)
            entity
        }) { "持久化配置快照失败" }

    private fun applyRollbackSnapshot(
        targetRevision: Int,
        operator: String,
        snapshot: GatewayConfigSnapshot
    ): GatewayReleaseEntity = requireNotNull(transactionTemplate.execute {
        val serviceIdMap = restoreServices(snapshot.services)
        restoreTargets(snapshot.targets, serviceIdMap)
        restoreRoutes(snapshot.routes, serviceIdMap)
        restoreTrafficPolicies(snapshot.trafficPolicies, serviceIdMap)
        restorePlugins(snapshot.plugins)
        restoreConsumers(snapshot.consumers)
        restoreIpRules(snapshot.ipRules)

        val nextRev = (latestRelease()?.revision ?: 0) + 1
        val entity = GatewayReleaseEntity(
            revision = nextRev,
            operator = operator,
            summary = "回滚配置至 rev #$targetRevision",
            changeCount = 1,
            snapshotJson = objectMapper.writeValueAsString(captureCurrentSnapshot()),
            createTime = System.currentTimeMillis()
        )
        releaseMapper.insert(entity)
        entity
    }) { "回滚配置快照失败" }

    private fun restoreServices(services: List<GatewayBackendServiceEntity>): Map<Long, Long> {
        serviceMapper.deleteByQuery(QueryWrapper.create().ge("id", 0L))
        val idMap = linkedMapOf<Long, Long>()
        services.forEach { old ->
            val oldId = old.id
            val copy = old.copy(id = null)
            serviceMapper.insert(copy)
            val newId = copy.id
            if (oldId != null && newId != null) {
                idMap[oldId] = newId
            }
        }
        return idMap
    }

    private fun restoreTargets(targets: List<GatewayUpstreamTargetEntity>, serviceIdMap: Map<Long, Long>) {
        targetMapper.deleteByQuery(QueryWrapper.create().ge("id", 0L))
        targets.forEach { target ->
            val mappedServiceId = serviceIdMap[target.serviceId] ?: return@forEach
            targetMapper.insert(target.copy(id = null, serviceId = mappedServiceId))
        }
    }

    private fun restoreRoutes(routes: List<GatewayRouteEntity>, serviceIdMap: Map<Long, Long>) {
        routeMapper.deleteByQuery(QueryWrapper.create().ge("id", 0L))
        routes.forEach { route ->
            val mappedServiceId = route.serviceId?.let { serviceIdMap[it] }
            routeMapper.insert(route.copy(id = null, serviceId = mappedServiceId))
        }
    }

    private fun restoreTrafficPolicies(policies: List<GatewayTrafficPolicyEntity>, serviceIdMap: Map<Long, Long>) {
        trafficPolicyMapper.deleteByQuery(QueryWrapper.create().ge("id", 0L))
        policies.forEach { policy ->
            val mappedServiceId = serviceIdMap[policy.serviceId] ?: return@forEach
            trafficPolicyMapper.insert(policy.copy(id = null, serviceId = mappedServiceId))
        }
    }

    private fun restorePlugins(plugins: List<GatewayPluginEntity>) {
        pluginMapper.deleteByQuery(QueryWrapper.create().ge("id", 0L))
        plugins.forEach { plugin -> pluginMapper.insert(plugin.copy(id = null)) }
    }

    private fun restoreConsumers(consumers: List<GatewayConsumerEntity>) {
        consumerMapper.deleteByQuery(QueryWrapper.create().ge("id", 0L))
        consumers.forEach { consumer -> consumerMapper.insert(consumer.copy(id = null)) }
    }

    private fun restoreIpRules(rules: List<GatewayIpRuleEntity>) {
        ipRuleMapper.deleteByQuery(QueryWrapper.create().ge("id", 0L))
        rules.forEach { rule -> ipRuleMapper.insert(rule.copy(id = null)) }
    }

    private fun captureCurrentSnapshot(): GatewayConfigSnapshot = GatewayConfigSnapshot(
        services = serviceMapper.selectListByQuery(QueryWrapper.create().orderByUnSafely("id asc")).orEmpty(),
        targets = targetMapper.selectListByQuery(QueryWrapper.create().orderByUnSafely("id asc")).orEmpty(),
        routes = routeMapper.selectListByQuery(QueryWrapper.create().orderByUnSafely("id asc")).orEmpty(),
        trafficPolicies = trafficPolicyMapper.selectListByQuery(QueryWrapper.create().orderByUnSafely("id asc")).orEmpty(),
        plugins = pluginMapper.selectListByQuery(QueryWrapper.create().orderByUnSafely("id asc")).orEmpty(),
        consumers = consumerMapper.selectListByQuery(QueryWrapper.create().orderByUnSafely("id asc")).orEmpty(),
        ipRules = ipRuleMapper.selectListByQuery(QueryWrapper.create().orderByUnSafely("id asc")).orEmpty()
    )

    private fun latestRelease(): GatewayReleaseEntity? = releaseMapper.selectListByQuery(
        QueryWrapper.create().orderByUnSafely("revision desc").limit(1)
    ).orEmpty().firstOrNull()

    private fun buildDefaultSummary(): String {
        val recent = pendingChanges.take(2)
        if (recent.isEmpty()) {
            return "手工触发网关全量配置热同步"
        }
        return recent.joinToString("；") { "${it.resource}：${it.detail}" }.take(240)
    }

    private fun toView(entity: GatewayReleaseEntity): GatewayReleaseView = GatewayReleaseView(
        id = entity.id,
        revision = entity.revision,
        operator = entity.operator,
        summary = entity.summary,
        changeCount = entity.changeCount,
        createTime = entity.createTime ?: 0L
    )

    private companion object {
        const val MAX_PENDING_ITEMS = 100
        val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())
    }
}
