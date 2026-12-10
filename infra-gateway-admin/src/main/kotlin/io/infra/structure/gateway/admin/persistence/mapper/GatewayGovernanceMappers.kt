package io.infra.structure.gateway.admin.persistence.mapper

import com.mybatisflex.core.BaseMapper
import io.infra.structure.gateway.admin.persistence.entity.GatewayConsumerEntity
import io.infra.structure.gateway.admin.persistence.entity.GatewayIpRuleEntity
import io.infra.structure.gateway.admin.persistence.entity.GatewayPluginEntity
import io.infra.structure.gateway.admin.persistence.entity.GatewayReleaseEntity
import io.infra.structure.gateway.admin.persistence.entity.GatewayTlsCertEntity
import io.infra.structure.gateway.admin.persistence.entity.GatewayTrafficPolicyEntity
import io.infra.structure.gateway.admin.persistence.entity.GatewayUpstreamTargetEntity
import org.apache.ibatis.annotations.Mapper

/** 上游实例节点数据访问。 */
@Mapper
interface GatewayUpstreamTargetMapper : BaseMapper<GatewayUpstreamTargetEntity>

/** 灰度与流量治理策略数据访问。 */
@Mapper
interface GatewayTrafficPolicyMapper : BaseMapper<GatewayTrafficPolicyEntity>

/** 网关插件配置数据访问。 */
@Mapper
interface GatewayPluginMapper : BaseMapper<GatewayPluginEntity>

/** TLS 证书数据访问。 */
@Mapper
interface GatewayTlsCertMapper : BaseMapper<GatewayTlsCertEntity>

/** API 消费者凭证数据访问。 */
@Mapper
interface GatewayConsumerMapper : BaseMapper<GatewayConsumerEntity>

/** IP 黑白名单规则数据访问。 */
@Mapper
interface GatewayIpRuleMapper : BaseMapper<GatewayIpRuleEntity>

/** 配置发布快照数据访问。 */
@Mapper
interface GatewayReleaseMapper : BaseMapper<GatewayReleaseEntity>
