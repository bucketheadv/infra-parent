package io.infra.structure.gateway.admin.persistence.mapper

import com.mybatisflex.core.BaseMapper
import io.infra.structure.gateway.admin.persistence.entity.GatewayRouteEntity
import org.apache.ibatis.annotations.Mapper

/** 网关路由配置表的数据访问 Mapper。 */
@Mapper
interface GatewayRouteMapper : BaseMapper<GatewayRouteEntity>
