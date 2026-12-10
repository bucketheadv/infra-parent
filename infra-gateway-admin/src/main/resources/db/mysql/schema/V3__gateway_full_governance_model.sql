-- =====================================================================
-- V3：补齐网关全量治理数据模型（多实例上游、灰度与流量治理、插件市场、
--     TLS 证书、API 消费者、IP 黑白名单、版本发布快照与路由元数据扩展）。
-- 适用于已执行 V2 迁移的存量库；新库可直接执行 infra_gateway_route.sql。
-- =====================================================================

ALTER TABLE `infra_gateway_backend_service`
    ADD COLUMN `protocol`                  VARCHAR(32)  NOT NULL DEFAULT 'HTTP/1.1'         COMMENT '协议类型：HTTP/1.1, HTTP/2, gRPC, HTTPS' AFTER `uri`,
    ADD COLUMN `lb_strategy`               VARCHAR(32)  NOT NULL DEFAULT 'WRR'              COMMENT '负载均衡策略：WRR, LEAST_CONN, EWMA, CHASH' AFTER `protocol`,
    ADD COLUMN `discovery_type`            VARCHAR(64)  NOT NULL DEFAULT 'STATIC'           COMMENT '服务发现来源：STATIC, K8S, NACOS, CONSUL' AFTER `lb_strategy`,
    ADD COLUMN `health_check_enabled`      TINYINT(1)   NOT NULL DEFAULT 1                  COMMENT '是否开启主动健康检查' AFTER `discovery_type`,
    ADD COLUMN `health_check_path`         VARCHAR(256) NOT NULL DEFAULT '/actuator/health' COMMENT '健康检查路径' AFTER `health_check_enabled`,
    ADD COLUMN `health_check_interval_sec` INT          NOT NULL DEFAULT 5                  COMMENT '健康检查间隔（秒）' AFTER `health_check_path`,
    ADD COLUMN `health_check_threshold`    INT          NOT NULL DEFAULT 3                  COMMENT '判定不健康的连续失败阈值' AFTER `health_check_interval_sec`;

ALTER TABLE `infra_gateway_route`
    ADD COLUMN `route_name`        VARCHAR(128) NOT NULL DEFAULT '' COMMENT '路由展示名称' AFTER `route_id`,
    ADD COLUMN `timeout_ms`        INT          NOT NULL DEFAULT 3000 COMMENT '转发超时时间（毫秒）' AFTER `filters_json`,
    ADD COLUMN `retries`           INT          NOT NULL DEFAULT 0    COMMENT '失败重试次数' AFTER `timeout_ms`,
    ADD COLUMN `plugin_codes_json` TEXT         NULL                  COMMENT '绑定插件编码 JSON 数组' AFTER `retries`;

CREATE TABLE IF NOT EXISTS `infra_gateway_upstream_target` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '实例主键',
    `service_id`      BIGINT       NOT NULL COMMENT '所属后端服务主键',
    `address`         VARCHAR(256) NOT NULL COMMENT '上游节点地址（host:port 或 URL）',
    `version_tag`     VARCHAR(64)  NOT NULL DEFAULT 'v1' COMMENT '实例版本标签',
    `weight`          INT          NOT NULL DEFAULT 100  COMMENT '流量权重（0-100）',
    `healthy`         TINYINT(1)   NOT NULL DEFAULT 1    COMMENT '当前是否健康',
    `manual_down`     TINYINT(1)   NOT NULL DEFAULT 0    COMMENT '是否人工下线/演练摘除',
    `last_latency_ms` INT          NOT NULL DEFAULT 0    COMMENT '最近一次探活延迟（毫秒）',
    `create_time`     BIGINT       NOT NULL COMMENT '创建时间戳（毫秒）',
    `update_time`     BIGINT       NOT NULL COMMENT '更新时间戳（毫秒）',
    PRIMARY KEY (`id`),
    KEY `idx_target_service_id` (`service_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '网关上游服务实例节点';

CREATE TABLE IF NOT EXISTS `infra_gateway_traffic_policy` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '策略主键',
    `service_id`      BIGINT       NOT NULL COMMENT '所属后端服务主键',
    `stable_version`  VARCHAR(64)  NOT NULL DEFAULT 'v1' COMMENT '稳定版本标签',
    `canary_version`  VARCHAR(64)  NOT NULL DEFAULT 'v2-canary' COMMENT '灰度版本标签',
    `canary_weight`   INT          NOT NULL DEFAULT 0 COMMENT '灰度分流比例（0-100）',
    `header_enabled`  TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否启用 Header 染色直达',
    `header_key`      VARCHAR(128) NOT NULL DEFAULT 'X-Canary' COMMENT '染色请求头名',
    `header_value`    VARCHAR(128) NOT NULL DEFAULT 'beta' COMMENT '染色请求头值',
    `mirror_enabled`  TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否启用影子流量镜像',
    `mirror_ratio`    INT          NOT NULL DEFAULT 0 COMMENT '影子镜像采样比例（0-100）',
    `mirror_target`   VARCHAR(256) NOT NULL DEFAULT '' COMMENT '影子镜像目标地址',
    `cb_enabled`      TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '是否开启自适应熔断',
    `cb_error_pct`    INT          NOT NULL DEFAULT 5 COMMENT '熔断错误率阈值（%）',
    `cb_min_requests` INT          NOT NULL DEFAULT 100 COMMENT '熔断触发最小请求数',
    `cb_break_sec`    INT          NOT NULL DEFAULT 30 COMMENT '熔断持续秒数',
    `create_time`     BIGINT       NOT NULL COMMENT '创建时间戳（毫秒）',
    `update_time`     BIGINT       NOT NULL COMMENT '更新时间戳（毫秒）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_traffic_service_id` (`service_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '网关灰度与流量治理策略';

CREATE TABLE IF NOT EXISTS `infra_gateway_plugin` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '插件主键',
    `plugin_code` VARCHAR(64)  NOT NULL COMMENT '插件唯一编码',
    `plugin_name` VARCHAR(128) NOT NULL COMMENT '插件展示名称',
    `category`    VARCHAR(32)  NOT NULL COMMENT '分类：traffic/auth/security/transform/observability/ai',
    `description` VARCHAR(512) NOT NULL DEFAULT '' COMMENT '功能描述',
    `scope_label` VARCHAR(64)  NOT NULL DEFAULT '全局默认' COMMENT '生效作用域说明',
    `enabled`     TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '是否启用',
    `config_json` TEXT         NOT NULL COMMENT '插件参数 JSON',
    `create_time` BIGINT       NOT NULL COMMENT '创建时间戳（毫秒）',
    `update_time` BIGINT       NOT NULL COMMENT '更新时间戳（毫秒）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_plugin_code` (`plugin_code`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '网关插件配置';

CREATE TABLE IF NOT EXISTS `infra_gateway_tls_cert` (
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '证书主键',
    `domain`         VARCHAR(256) NOT NULL COMMENT '绑定域名（支持通配符）',
    `issuer`         VARCHAR(128) NOT NULL DEFAULT 'Let''s Encrypt ACME' COMMENT '签发机构',
    `tls_version`    VARCHAR(32)  NOT NULL DEFAULT 'TLS 1.3' COMMENT 'TLS 协议版本',
    `mtls_enabled`   TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否启用双向认证 mTLS',
    `cert_pem`       TEXT         NULL COMMENT '证书 PEM 内容',
    `key_pem`        TEXT         NULL COMMENT '私钥 PEM 内容（仅服务端保存）',
    `not_after_time` BIGINT       NOT NULL COMMENT '过期时间戳（毫秒）',
    `validity_days`  INT          NOT NULL DEFAULT 90 COMMENT '证书总有效天数',
    `create_time`    BIGINT       NOT NULL COMMENT '创建时间戳（毫秒）',
    `update_time`    BIGINT       NOT NULL COMMENT '更新时间戳（毫秒）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_cert_domain` (`domain`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '网关 TLS 证书管理';

CREATE TABLE IF NOT EXISTS `infra_gateway_consumer` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '消费者主键',
    `consumer_name`   VARCHAR(128) NOT NULL COMMENT '消费者应用标识',
    `tier`            VARCHAR(32)  NOT NULL DEFAULT 'Standard' COMMENT '配额等级：Enterprise/Pro/Standard',
    `api_key`         VARCHAR(128) NOT NULL COMMENT '访问凭证 API Key',
    `rpm_limit`       INT          NOT NULL DEFAULT 3000 COMMENT '每分钟配额上限',
    `acl_groups_json` VARCHAR(512) NOT NULL DEFAULT '[]' COMMENT 'ACL 权限组 JSON 数组',
    `enabled`         TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '是否启用',
    `create_time`     BIGINT       NOT NULL COMMENT '创建时间戳（毫秒）',
    `update_time`     BIGINT       NOT NULL COMMENT '更新时间戳（毫秒）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_consumer_name` (`consumer_name`),
    UNIQUE KEY `uk_consumer_api_key` (`api_key`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '网关 API 消费者凭证';

CREATE TABLE IF NOT EXISTS `infra_gateway_ip_rule` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '规则主键',
    `cidr`        VARCHAR(64)  NOT NULL COMMENT 'IP 或 CIDR 网段',
    `action`      VARCHAR(16)  NOT NULL DEFAULT 'DENY' COMMENT '策略动作：ALLOW / DENY',
    `reason`      VARCHAR(256) NOT NULL DEFAULT '' COMMENT '封禁或放行原因',
    `hit_count`   BIGINT       NOT NULL DEFAULT 0 COMMENT '累计命中次数',
    `create_time` BIGINT       NOT NULL COMMENT '创建时间戳（毫秒）',
    `update_time` BIGINT       NOT NULL COMMENT '更新时间戳（毫秒）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_ip_cidr` (`cidr`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '网关 IP 黑白名单规则';

CREATE TABLE IF NOT EXISTS `infra_gateway_release` (
    `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '发布记录主键',
    `revision`      INT          NOT NULL COMMENT '递增版本号',
    `operator`      VARCHAR(64)  NOT NULL DEFAULT 'admin' COMMENT '发布操作人',
    `summary`       VARCHAR(512) NOT NULL DEFAULT '' COMMENT '变更摘要说明',
    `change_count`  INT          NOT NULL DEFAULT 0 COMMENT '本次发布包含的变更条数',
    `snapshot_json` LONGTEXT     NOT NULL COMMENT '全量配置快照 JSON',
    `create_time`   BIGINT       NOT NULL COMMENT '发布时间戳（毫秒）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_release_revision` (`revision`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '网关配置发布快照与回滚历史';
