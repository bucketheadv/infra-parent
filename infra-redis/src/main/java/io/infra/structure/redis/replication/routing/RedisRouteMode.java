package io.infra.structure.redis.replication.routing;

/**
 * Redis 模板路由视图模式。
 *
 * @author codex
 */
public enum RedisRouteMode {
    /**
     * 按命令读写属性及读偏好自动路由
     */
    AUTO,
    /**
     * 强制路由到主节点
     */
    MASTER_ONLY,
    /**
     * 优先路由到从节点
     */
    REPLICA_ONLY
}
