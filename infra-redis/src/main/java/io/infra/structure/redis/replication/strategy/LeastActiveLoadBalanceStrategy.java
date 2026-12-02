package io.infra.structure.redis.replication.strategy;

import io.infra.structure.redis.constants.LoadBalanceEnum;
import io.infra.structure.redis.replication.topology.RedisEndpoint;

import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 最少活跃请求数负载均衡策略。
 *
 * @author codex
 */
public class LeastActiveLoadBalanceStrategy implements RedisLoadBalanceStrategy {

    @Override
    public LoadBalanceEnum supportType() {
        return LoadBalanceEnum.least_active;
    }

    @Override
    public List<RedisEndpoint> order(List<RedisEndpoint> endpoints, AtomicLong counter) {
        int startIndex = Math.floorMod(counter.getAndIncrement(), endpoints.size());
        List<RedisEndpoint> rotated = RedisLoadBalanceStrategy.rotateFrom(endpoints, startIndex);
        rotated.sort(Comparator.comparingInt(RedisEndpoint::getActiveRequests));
        return rotated;
    }
}
