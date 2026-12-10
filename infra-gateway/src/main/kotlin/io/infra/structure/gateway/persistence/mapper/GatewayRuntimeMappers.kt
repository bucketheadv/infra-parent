package io.infra.structure.gateway.persistence.mapper

import com.mybatisflex.core.BaseMapper
import io.infra.structure.gateway.persistence.entity.RuntimeBackendServiceEntity
import io.infra.structure.gateway.persistence.entity.RuntimeConsumerEntity
import io.infra.structure.gateway.persistence.entity.RuntimeIpRuleEntity
import io.infra.structure.gateway.persistence.entity.RuntimePluginEntity
import io.infra.structure.gateway.persistence.entity.RuntimeReleaseEntity
import io.infra.structure.gateway.persistence.entity.RuntimeTrafficPolicyEntity
import io.infra.structure.gateway.persistence.entity.RuntimeUpstreamTargetEntity
import org.apache.ibatis.annotations.Mapper

@Mapper
interface RuntimeBackendServiceMapper : BaseMapper<RuntimeBackendServiceEntity>

@Mapper
interface RuntimeUpstreamTargetMapper : BaseMapper<RuntimeUpstreamTargetEntity>

@Mapper
interface RuntimeTrafficPolicyMapper : BaseMapper<RuntimeTrafficPolicyEntity>

@Mapper
interface RuntimePluginMapper : BaseMapper<RuntimePluginEntity>

@Mapper
interface RuntimeConsumerMapper : BaseMapper<RuntimeConsumerEntity>

@Mapper
interface RuntimeIpRuleMapper : BaseMapper<RuntimeIpRuleEntity>

@Mapper
interface RuntimeReleaseMapper : BaseMapper<RuntimeReleaseEntity>
