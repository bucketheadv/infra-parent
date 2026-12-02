package io.infra.structure.redis.replication.strategy;

import io.infra.structure.redis.constants.LoadBalanceEnum;
import io.infra.structure.redis.replication.topology.RedisEndpoint;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 加权轮询负载均衡策略。
 *
 * @author codex
 */
public class WeightRoundRobinLoadBalanceStrategy implements RedisLoadBalanceStrategy {

    @Override
    public LoadBalanceEnum supportType() {
        return LoadBalanceEnum.weight_round_robin;
    }

    @Override
    public List<RedisEndpoint> order(List<RedisEndpoint> endpoints, AtomicLong counter) {
        int totalWeight = calculateTotalWeight(endpoints);
        if (totalWeight <= endpoints.size()) {
            int startIndex = Math.floorMod(counter.getAndIncrement(), endpoints.size());
            return RedisLoadBalanceStrategy.rotateFrom(endpoints, startIndex);
        }
        int target = Math.floorMod(counter.getAndIncrement(), totalWeight);
        int chosenIndex = pickWeightedIndex(endpoints, target);
        return RedisLoadBalanceStrategy.rotateFrom(endpoints, chosenIndex);
    }

    private int calculateTotalWeight(List<RedisEndpoint> endpoints) {
        int totalWeight = 0;
        for (RedisEndpoint endpoint : endpoints) {
            totalWeight += Math.max(endpoint.getWeight(), 1);
        }
        return totalWeight;
    }

    private int pickWeightedIndex(List<RedisEndpoint> endpoints, int target) {
        int accumulated = 0;
        for (int i = 0; i < endpoints.size(); i++) {
            accumulated += Math.max(endpoints.get(i).getWeight(), 1);
            if (target < accumulated) {
                return i;
            }
        }
        return 0;
    }
}
