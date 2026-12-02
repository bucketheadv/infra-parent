package io.infra.structure.redis.replication.strategy;

import io.infra.structure.redis.constants.LoadBalanceEnum;
import io.infra.structure.redis.replication.topology.RedisEndpoint;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 轮询负载均衡策略。
 *
 * @author codex
 */
public class RoundRobinLoadBalanceStrategy implements RedisLoadBalanceStrategy {

    @Override
    public LoadBalanceEnum supportType() {
        return LoadBalanceEnum.round_robin;
    }

    @Override
    public List<RedisEndpoint> order(List<RedisEndpoint> endpoints, AtomicLong counter) {
        int startIndex = Math.floorMod(counter.getAndIncrement(), endpoints.size());
        return RedisLoadBalanceStrategy.rotateFrom(endpoints, startIndex);
    }
}
