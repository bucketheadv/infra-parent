package io.infra.structure.redis.replication.topology;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import redis.clients.jedis.Connection;
import redis.clients.jedis.ConnectionPool;
import redis.clients.jedis.Jedis;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Jedis 连接端点封装，负责维护节点可用状态、活跃并发数、故障短暂下线与重连探活恢复。
 *
 * @author codex
 */
@Slf4j
@Getter
public class RedisEndpoint {
    /**
     * 所属节点组名称
     */
    private final String nodeGroupName;

    /**
     * 节点地址，格式 host:port
     */
    private final String address;

    /**
     * 是否为主节点
     */
    private final boolean master;

    /**
     * Jedis 底层连接池
     */
    private final ConnectionPool pool;

    /**
     * 节点权重（最小为 1）
     */
    private final int weight;

    /**
     * 当前活跃请求数（用于 least_active 负载均衡）
     */
    private final AtomicInteger activeCount = new AtomicInteger(0);

    /**
     * 连续失败次数
     */
    private final AtomicInteger consecutiveFailures = new AtomicInteger(0);

    /**
     * 故障隔离截止时间戳（0 表示健康在线）
     */
    private volatile long isolatedUntilMillis = 0L;

    public RedisEndpoint(String nodeGroupName, String address, boolean master, ConnectionPool pool) {
        this(nodeGroupName, address, master, pool, 1);
    }

    public RedisEndpoint(String nodeGroupName, String address, boolean master, ConnectionPool pool, int weight) {
        this.nodeGroupName = nodeGroupName;
        this.address = address;
        this.master = master;
        this.pool = pool;
        this.weight = Math.max(weight, 1);
    }

    public boolean isAvailable(long now) {
        return now >= isolatedUntilMillis;
    }

    public boolean isIsolated() {
        return isolatedUntilMillis > 0L;
    }

    public void incrementActive() {
        activeCount.incrementAndGet();
    }

    public void decrementActive() {
        activeCount.decrementAndGet();
    }

    public int getActiveRequests() {
        return Math.max(activeCount.get(), 0);
    }

    /**
     * 标记节点访问失败并触发短暂下线隔离，同时驱逐连接池中可能已断开的空闲连接。
     *
     * @param cooldownMillis 隔离时长，单位毫秒
     */
    public void markFailure(long cooldownMillis) {
        this.consecutiveFailures.incrementAndGet();
        this.isolatedUntilMillis = System.currentTimeMillis() + Math.max(cooldownMillis, 0L);
        if (pool == null || pool.isClosed()) {
            return;
        }
        try {
            pool.clear();
        } catch (Exception e) {
            log.warn("redis连接池清理空闲连接失败, endpoint: {}", address, e);
        }
    }

    /**
     * 标记节点恢复正常在线。
     */
    public void markSuccess() {
        this.consecutiveFailures.set(0);
        this.isolatedUntilMillis = 0L;
    }

    /**
     * 主动发起 PING 探活重连，成功则立即恢复节点上线状态。
     *
     * @return 是否探活成功并恢复上线
     */
    public boolean probeAndRecover() {
        if (pool == null || pool.isClosed()) {
            return false;
        }
        try (Connection connection = pool.getResource();
             Jedis jedis = new Jedis(connection)) {
            if (!"PONG".equalsIgnoreCase(jedis.ping())) {
                return false;
            }
            markSuccess();
            return true;
        } catch (Exception e) {
            log.debug("redis节点探活未就绪, endpoint: {}", address, e);
            return false;
        }
    }
}
