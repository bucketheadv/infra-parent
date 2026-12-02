package io.infra.structure.redis.replication.strategy;

import io.infra.structure.redis.constants.LoadBalanceEnum;
import io.infra.structure.redis.replication.topology.RedisEndpoint;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 随机负载均衡策略。
 *
 * @author codex
 */
public class RandomLoadBalanceStrategy implements RedisLoadBalanceStrategy {

    @Override
    public LoadBalanceEnum supportType() {
        return LoadBalanceEnum.random;
    }

    @Override
    public List<RedisEndpoint> order(List<RedisEndpoint> endpoints, AtomicLong counter) {
        Collections.shuffle(endpoints, ThreadLocalRandom.current());
        return endpoints;
    }
}
