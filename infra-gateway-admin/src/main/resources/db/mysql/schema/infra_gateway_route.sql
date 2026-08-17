-- =====================================================================
-- 网关路由配置表：供 infra-gateway（读取生效）与 infra-gateway-admin（读写维护）共用。
-- 业务模型为“后端服务（infra_gateway_backend_service） -> 多条路由规则”；
-- service_id 只供管理端归属和聚合，网关仍直接读取本表中已展平的 uri。
-- 断言与过滤器以 JSON 数组存储，格式与 Spring Cloud Gateway RouteDefinition 一致。
-- 此格式仅是网关内部持久化格式；管理 API 统一使用 {type,params} 规则对象：
--   predicate_rules: [{"type":"Path","params":{"patterns":"/order/**"}}]
--   filter_rules:    [{"type":"StripPrefix","params":{"parts":"1"}}]
-- 持久化示例：
--   predicates: [{"name":"Path","args":{"patterns":"/order/**"}}]
--   filters:    [{"name":"StripPrefix","args":{"parts":"1"}}]
-- =====================================================================
CREATE TABLE IF NOT EXISTS `infra_gateway_backend_service` (
    `id`           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '服务主键',
    `service_key`  VARCHAR(128) NOT NULL COMMENT '服务标识',
    `service_name` VARCHAR(128) NOT NULL COMMENT '服务名称',
    `uri`          VARCHAR(512) NOT NULL COMMENT '目标服务地址',
    `create_time`  BIGINT       NOT NULL COMMENT '创建时间戳（毫秒）',
    `update_time`  BIGINT       NOT NULL COMMENT '更新时间戳（毫秒）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_service_key` (`service_key`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '网关后端服务';

CREATE TABLE IF NOT EXISTS `infra_gateway_route` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '路由主键',
    `service_id`      BIGINT       NULL COMMENT '所属后端服务主键',
    `route_id`        VARCHAR(128) NOT NULL COMMENT '路由唯一标识，对应 RouteDefinition.id',
    `uri`             VARCHAR(512) NOT NULL COMMENT '目标服务地址，如 lb://order-service 或 http://127.0.0.1:8080',
    `predicates_json` TEXT         NOT NULL COMMENT '断言定义 JSON 数组',
    `filters_json`    TEXT         NOT NULL COMMENT '过滤器定义 JSON 数组',
    `order`           INT          NOT NULL DEFAULT 0 COMMENT '路由优先级，数值越小优先级越高',
    `enabled`         TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '是否启用：1 启用，0 停用',
    `create_time`     BIGINT       NOT NULL COMMENT '创建时间戳（毫秒）',
    `update_time`     BIGINT       NOT NULL COMMENT '更新时间戳（毫秒）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_route_id` (`route_id`),
    KEY `idx_service_id` (`service_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '网关动态路由配置';
