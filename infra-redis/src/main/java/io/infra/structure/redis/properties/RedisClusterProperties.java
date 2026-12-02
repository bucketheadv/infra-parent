package io.infra.structure.redis.properties;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * Redis Cluster 配置。
 *
 * @author codex
 */
@Data
public class RedisClusterProperties {
    /**
     * 种子节点列表
     */
    private List<RedisClusterNodeProperties> nodes = new ArrayList<>();

    /**
     * cluster 客户端公共配置
     */
    private RedisProperties client = new RedisProperties();

    /**
     * Redis Cluster 最大尝试次数
     */
    private int maxAttempts = 5;

    /**
     * 集群拓扑定时刷新间隔（毫秒）；小于等于 0 时不开启主动定时刷新
     */
    private long topologyRefreshPeriodMillis = 30_000L;

    /**
     * 单次命令跨重试最大总耗时（毫秒）；小于等于 0 时按 socketTimeoutMillis * maxAttempts 推导
     */
    private long maxTotalRetriesDurationMillis = 0L;

    /**
     * 是否为集群从节点连接启用 READONLY 模式以允许副本读
     */
    private boolean readOnlyReplicas = false;
}
