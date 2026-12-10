package io.infra.structure.gateway.admin.service

import com.mybatisflex.core.query.QueryWrapper
import io.infra.structure.gateway.admin.dto.GatewayConsumerView
import io.infra.structure.gateway.admin.dto.GatewayIpRuleView
import io.infra.structure.gateway.admin.dto.GatewayTlsCertView
import io.infra.structure.gateway.admin.dto.SaveConsumerRequest
import io.infra.structure.gateway.admin.dto.SaveIpRuleRequest
import io.infra.structure.gateway.admin.dto.SaveTlsCertRequest
import io.infra.structure.gateway.admin.persistence.entity.GatewayConsumerEntity
import io.infra.structure.gateway.admin.persistence.entity.GatewayIpRuleEntity
import io.infra.structure.gateway.admin.persistence.entity.GatewayTlsCertEntity
import io.infra.structure.gateway.admin.persistence.mapper.GatewayConsumerMapper
import io.infra.structure.gateway.admin.persistence.mapper.GatewayIpRuleMapper
import io.infra.structure.gateway.admin.persistence.mapper.GatewayRouteMapper
import io.infra.structure.gateway.admin.persistence.mapper.GatewayTlsCertMapper
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.ObjectMapper
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/** 安全中心服务：管理 TLS 证书、API 消费者凭证与 IP 黑白名单。 */
@Service
class GatewaySecurityService(
    private val certMapper: GatewayTlsCertMapper,
    private val consumerMapper: GatewayConsumerMapper,
    private val ipRuleMapper: GatewayIpRuleMapper,
    private val routeMapper: GatewayRouteMapper,
    private val dataPlaneClient: GatewayDataPlaneClient,
    private val releaseService: GatewayReleaseService,
    private val objectMapper: ObjectMapper
) {

    private val secureRandom = SecureRandom()

    // ==================== TLS 证书管理 ====================

    /** 查询全部 TLS 证书，动态计算剩余天数与匹配路由数。 */
    fun listCerts(): List<GatewayTlsCertView> {
        val certs = certMapper.selectListByQuery(QueryWrapper.create().orderByUnSafely("not_after_time asc")).orEmpty()
        val routePredicates = routeMapper.selectListByQuery(QueryWrapper.create()).orEmpty().map { it.predicatesJson }
        val now = System.currentTimeMillis()
        return certs.map { cert -> toCertView(cert, now, countMatchedRoutes(cert.domain, routePredicates)) }
    }

    /** 签发或录入一张 TLS 证书。 */
    @Transactional
    fun saveCert(request: SaveTlsCertRequest): GatewayTlsCertView {
        val domain = request.domain.trim().lowercase()
        val existing = certMapper.selectOneByQuery(QueryWrapper.create().eq("domain", domain))
        require(existing == null) { "域名证书已存在：$domain" }
        val now = System.currentTimeMillis()
        val entity = GatewayTlsCertEntity(
            domain = domain,
            issuer = request.issuer.trim().ifEmpty { "Let's Encrypt ACME" },
            tlsVersion = normalizeTlsVersion(request.tlsVersion),
            mtlsEnabled = request.mtlsEnabled,
            certPem = request.certPem,
            keyPem = request.keyPem,
            notAfterTime = now + TimeUnit.DAYS.toMillis(request.validityDays.toLong()),
            validityDays = request.validityDays,
            createTime = now,
            updateTime = now
        )
        certMapper.insert(entity)
        releaseService.recordChange("CREATE", "TLS/$domain", "签发/录入 ${entity.tlsVersion} 证书（有效期 ${entity.validityDays} 天）")
        val routePredicates = routeMapper.selectListByQuery(QueryWrapper.create()).orEmpty().map { it.predicatesJson }
        return toCertView(entity, now, countMatchedRoutes(domain, routePredicates))
    }

    /** 切换证书的双向 mTLS 强制开关。 */
    @Transactional
    fun toggleMtls(id: Long, enabled: Boolean): GatewayTlsCertView {
        val cert = requireCert(id)
        cert.mtlsEnabled = enabled
        cert.updateTime = System.currentTimeMillis()
        certMapper.update(cert)
        releaseService.recordChange("UPDATE", "TLS/${cert.domain}", if (enabled) "启用双向 mTLS" else "关闭双向 mTLS")
        val routePredicates = routeMapper.selectListByQuery(QueryWrapper.create()).orEmpty().map { it.predicatesJson }
        return toCertView(cert, System.currentTimeMillis(), countMatchedRoutes(cert.domain, routePredicates))
    }

    /** 一键 ACME 续签证书（顺延 90 天并升级为 TLS 1.3）。 */
    @Transactional
    fun renewCert(id: Long): GatewayTlsCertView {
        val cert = requireCert(id)
        val now = System.currentTimeMillis()
        cert.issuer = "Let's Encrypt ACME"
        cert.tlsVersion = "TLS 1.3"
        cert.validityDays = ACME_RENEW_DAYS
        cert.notAfterTime = now + TimeUnit.DAYS.toMillis(ACME_RENEW_DAYS.toLong())
        cert.updateTime = now
        certMapper.update(cert)
        releaseService.recordChange("UPDATE", "TLS/${cert.domain}", "ACME 自动续签 90 天并切换 TLS 1.3")
        val routePredicates = routeMapper.selectListByQuery(QueryWrapper.create()).orEmpty().map { it.predicatesJson }
        return toCertView(cert, now, countMatchedRoutes(cert.domain, routePredicates))
    }

    /** 删除证书。 */
    @Transactional
    fun deleteCert(id: Long) {
        val cert = requireCert(id)
        certMapper.deleteByQuery(QueryWrapper.create().eq("id", id))
        releaseService.recordChange("DELETE", "TLS/${cert.domain}", "删除域名证书")
    }

    // ==================== API 消费者凭证 ====================

    /** 查询全部 API 消费者并合并数据面当前分钟配额使用率。 */
    fun listConsumers(): List<GatewayConsumerView> {
        val consumers = consumerMapper.selectListByQuery(QueryWrapper.create().orderByUnSafely("id asc")).orEmpty()
        val usedMap = dataPlaneClient.fetchMetrics("15m")?.consumerRpmUsed.orEmpty()
        return consumers.map { entity -> toConsumerView(entity, usedMap[entity.consumerName] ?: 0L) }
    }

    /** 新建 API 消费者并自动生成高熵密钥。 */
    @Transactional
    fun saveConsumer(request: SaveConsumerRequest): GatewayConsumerView {
        val name = request.consumerName.trim()
        val existing = consumerMapper.selectOneByQuery(QueryWrapper.create().eq("consumer_name", name))
        require(existing == null) { "消费者标识已存在：$name" }

        val tier = normalizeTier(request.tier)
        val rpm = request.rpmLimit ?: defaultRpmForTier(tier)
        val aclGroups = request.aclGroups.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            .ifEmpty { listOf("default") }
        val now = System.currentTimeMillis()
        val entity = GatewayConsumerEntity(
            consumerName = name,
            tier = tier,
            apiKey = generateApiKey(),
            rpmLimit = rpm,
            aclGroupsJson = objectMapper.writeValueAsString(aclGroups),
            enabled = true,
            createTime = now,
            updateTime = now
        )
        consumerMapper.insert(entity)
        releaseService.recordChange("CREATE", "Consumer/$name", "创建 $tier 级 API 消费者凭证（${rpm} RPM）")
        return toConsumerView(entity, 0L)
    }

    /** 轮换消费者 API Key。 */
    @Transactional
    fun rotateConsumerKey(id: Long): GatewayConsumerView {
        val entity = requireConsumer(id)
        entity.apiKey = generateApiKey()
        entity.updateTime = System.currentTimeMillis()
        consumerMapper.update(entity)
        releaseService.recordChange("UPDATE", "Consumer/${entity.consumerName}", "轮换 API Key 访问密钥")
        return toConsumerView(entity, 0L)
    }

    /** 删除 API 消费者。 */
    @Transactional
    fun deleteConsumer(id: Long) {
        val entity = requireConsumer(id)
        consumerMapper.deleteByQuery(QueryWrapper.create().eq("id", id))
        releaseService.recordChange("DELETE", "Consumer/${entity.consumerName}", "吊销并删除消费者凭证")
    }

    // ==================== IP 黑白名单 ====================

    /** 查询全部 IP 黑白名单规则，叠加数据面实时命中次数。 */
    fun listIpRules(): List<GatewayIpRuleView> {
        val rules = ipRuleMapper.selectListByQuery(QueryWrapper.create().orderByUnSafely("id desc")).orEmpty()
        val liveHits = dataPlaneClient.fetchMetrics("1h")?.ipRuleHits.orEmpty()
        return rules.map { entity ->
            GatewayIpRuleView(
                id = entity.id,
                cidr = entity.cidr,
                action = entity.action,
                reason = entity.reason,
                hitCount = entity.hitCount + (liveHits[entity.cidr] ?: 0L),
                createTime = entity.createTime
            )
        }
    }

    /** 添加一条 IP/CIDR 黑白名单规则。 */
    @Transactional
    fun saveIpRule(request: SaveIpRuleRequest): GatewayIpRuleView {
        val cidr = normalizeCidr(request.cidr)
        val action = request.action.trim().uppercase()
        require(action == "ALLOW" || action == "DENY") { "策略动作仅支持 ALLOW 或 DENY" }
        val existing = ipRuleMapper.selectOneByQuery(QueryWrapper.create().eq("cidr", cidr))
        require(existing == null) { "该 IP/CIDR 规则已存在：$cidr" }

        val now = System.currentTimeMillis()
        val entity = GatewayIpRuleEntity(
            cidr = cidr,
            action = action,
            reason = request.reason.trim().ifEmpty { if (action == "DENY") "手工封禁来源 IP" else "手工放行来源白名单" },
            hitCount = 0L,
            createTime = now,
            updateTime = now
        )
        ipRuleMapper.insert(entity)
        releaseService.recordChange("CREATE", "IP/$cidr", "新增 $action 规则：${entity.reason}")
        return GatewayIpRuleView(
            id = entity.id,
            cidr = entity.cidr,
            action = entity.action,
            reason = entity.reason,
            hitCount = entity.hitCount,
            createTime = entity.createTime
        )
    }

    /** 移除一条 IP 黑白名单规则。 */
    @Transactional
    fun deleteIpRule(id: Long) {
        val existing = ipRuleMapper.selectOneByQuery(QueryWrapper.create().eq("id", id))
            ?: throw IllegalArgumentException("IP 规则不存在：id=$id")
        ipRuleMapper.deleteByQuery(QueryWrapper.create().eq("id", id))
        releaseService.recordChange("DELETE", "IP/${existing.cidr}", "移除 ${existing.action} 规则")
    }

    private fun requireCert(id: Long): GatewayTlsCertEntity =
        certMapper.selectOneByQuery(QueryWrapper.create().eq("id", id))
            ?: throw IllegalArgumentException("TLS 证书不存在：id=$id")

    private fun requireConsumer(id: Long): GatewayConsumerEntity =
        consumerMapper.selectOneByQuery(QueryWrapper.create().eq("id", id))
            ?: throw IllegalArgumentException("消费者不存在：id=$id")

    private fun toCertView(entity: GatewayTlsCertEntity, nowMs: Long, matchedRoutes: Int): GatewayTlsCertView {
        val diffMs = entity.notAfterTime - nowMs
        val days = if (diffMs >= 0L) {
            diffMs / TimeUnit.DAYS.toMillis(1L)
        } else {
            -(((-diffMs) / TimeUnit.DAYS.toMillis(1L)) + 1L)
        }
        return GatewayTlsCertView(
            id = entity.id,
            domain = entity.domain,
            issuer = entity.issuer,
            tlsVersion = entity.tlsVersion,
            mtlsEnabled = entity.mtlsEnabled,
            remainingDays = days,
            validityDays = entity.validityDays.coerceAtLeast(1),
            notAfterTime = entity.notAfterTime,
            matchedRouteCount = matchedRoutes
        )
    }

    private fun toConsumerView(entity: GatewayConsumerEntity, currentMinuteUsed: Long): GatewayConsumerView {
        val acls = runCatching {
            objectMapper.readValue(entity.aclGroupsJson, object : TypeReference<List<String>>() {})
        }.getOrElse { emptyList() }
        val pct = if (entity.rpmLimit <= 0) 0 else ((currentMinuteUsed * 100L) / entity.rpmLimit.toLong()).toInt().coerceIn(0, 100)
        return GatewayConsumerView(
            id = entity.id,
            consumerName = entity.consumerName,
            tier = entity.tier,
            apiKey = entity.apiKey,
            rpmLimit = entity.rpmLimit,
            usedPct = pct,
            aclGroups = acls,
            enabled = entity.enabled
        )
    }

    private fun countMatchedRoutes(domain: String, predicateJsons: List<String>): Int {
        val cleanDomain = domain.removePrefix("*.")
        return predicateJsons.count { json -> json.contains(cleanDomain, ignoreCase = true) }
    }

    private fun generateApiKey(): String {
        val bytes = ByteArray(12)
        secureRandom.nextBytes(bytes)
        val hex = bytes.joinToString("") { "%02x".format(it) }
        return "agw_live_$hex"
    }

    private fun normalizeTlsVersion(raw: String): String = when (raw.trim().uppercase()) {
        "TLS 1.2", "TLS1.2", "TLSV1.2" -> "TLS 1.2"
        else -> "TLS 1.3"
    }

    private fun normalizeTier(raw: String): String = when (raw.trim().lowercase()) {
        "enterprise" -> "Enterprise"
        "pro" -> "Pro"
        else -> "Standard"
    }

    private fun defaultRpmForTier(tier: String): Int = when (tier) {
        "Enterprise" -> 60000
        "Pro" -> 15000
        else -> 3000
    }

    private fun normalizeCidr(raw: String): String {
        val trimmed = raw.trim()
        val withPrefix = if ('/' in trimmed) trimmed else "$trimmed/32"
        val parts = withPrefix.split('/')
        require(parts.size == 2) { "IP/CIDR 格式不合法：$raw" }
        val prefix = parts[1].toIntOrNull()
            ?: throw IllegalArgumentException("CIDR 掩码位数必须为整数：$raw")
        require(prefix in 0..32) { "IPv4 CIDR 掩码位数须在 0-32 之间：$raw" }
        val octets = parts[0].split('.')
        require(octets.size == 4 && octets.all { it.toIntOrNull() in 0..255 }) {
            "IPv4 地址格式不合法：$raw"
        }
        return "${octets.joinToString(".")}/$prefix"
    }

    private companion object {
        const val ACME_RENEW_DAYS = 90
    }
}
