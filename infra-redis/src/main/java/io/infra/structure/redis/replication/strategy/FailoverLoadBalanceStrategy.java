package io.infra.structure.redis.replication.strategy;

import io.infra.structure.redis.constants.LoadBalanceEnum;
import io.infra.structure.redis.replication.topology.RedisEndpoint;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 顺序故障转移负载均衡策略（始终优先首个健康节点）。
 *
 * @author codex
 */
public class FailoverLoadBalanceStrategy implements RedisLoadBalanceStrategy {

    @Override
    public LoadBalanceEnum supportType() {
        return LoadBalanceEnum.failover;
    }

    @Override
    public List<RedisEndpoint> order(List<RedisEndpoint> endpoints, AtomicLong counter) {
        return endpoints;
    }
}
