package io.infra.structure.gateway.admin.persistence.mapper

import com.mybatisflex.core.BaseMapper
import io.infra.structure.gateway.admin.persistence.entity.GatewayBackendServiceEntity
import org.apache.ibatis.annotations.Mapper

/** 后端服务数据访问。 */
@Mapper
interface GatewayBackendServiceMapper : BaseMapper<GatewayBackendServiceEntity>
