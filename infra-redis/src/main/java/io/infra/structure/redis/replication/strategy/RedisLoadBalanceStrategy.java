package io.infra.structure.redis.replication.strategy;

import io.infra.structure.redis.constants.LoadBalanceEnum;
import io.infra.structure.redis.replication.topology.RedisEndpoint;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Redis 候选节点负载均衡策略接口。
 *
 * @author codex
 */
public interface RedisLoadBalanceStrategy {

    /**
     * 声明当前策略支持的负载均衡枚举类型。
     *
     * @return 负载均衡枚举 {@link LoadBalanceEnum}
     */
    LoadBalanceEnum supportType();

    /**
     * 对候选节点列表执行负载均衡排序。
     *
     * @param endpoints 待排序候选节点副本（非空且长度大于 1）
     * @param counter   调度计数器
     * @return 排序后的候选节点列表
     */
    List<RedisEndpoint> order(List<RedisEndpoint> endpoints, AtomicLong counter);

    /**
     * 从指定起始下标环形展开候选节点列表。
     *
     * @param endpoints  候选节点列表
     * @param startIndex 起始索引
     * @return 旋转后的新列表
     */
    static List<RedisEndpoint> rotateFrom(List<RedisEndpoint> endpoints, int startIndex) {
        int size = endpoints.size();
        int normalized = Math.floorMod(startIndex, size);
        if (normalized == 0) {
            return endpoints;
        }
        List<RedisEndpoint> rotated = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            rotated.add(endpoints.get((normalized + i) % size));
        }
        return rotated;
    }
}
