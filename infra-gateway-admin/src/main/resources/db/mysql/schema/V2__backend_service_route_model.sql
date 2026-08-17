-- 为已创建的 infra_gateway_route 表执行本迁移；新库可直接执行 infra_gateway_route.sql。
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

ALTER TABLE `infra_gateway_route`
    ADD COLUMN `service_id` BIGINT NULL COMMENT '所属后端服务主键' AFTER `id`,
    ADD KEY `idx_service_id` (`service_id`);

-- 历史路由不会自动猜测服务归属。迁移后它们仍可转发，管理台标记为“未归属服务”；
-- 请创建服务后逐条编辑并关联，以获得服务维度的路由管理能力。
