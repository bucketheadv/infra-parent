package io.infra.structure.redis.replication.strategy;

import io.infra.structure.redis.constants.LoadBalanceEnum;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 负载均衡策略注册表，实现 O(1) 策略查找与零硬编码分支扩展。
 *
 * @author codex
 */
public class RedisLoadBalanceRegistry {
    /**
     * 策略映射表
     */
    private final Map<LoadBalanceEnum, RedisLoadBalanceStrategy> strategyMap;

    public RedisLoadBalanceRegistry() {
        this(List.of(
                new RoundRobinLoadBalanceStrategy(),
                new RandomLoadBalanceStrategy(),
                new WeightRoundRobinLoadBalanceStrategy(),
                new LeastActiveLoadBalanceStrategy(),
                new FailoverLoadBalanceStrategy()
        ));
    }

    public RedisLoadBalanceRegistry(List<RedisLoadBalanceStrategy> strategies) {
        if (strategies == null || strategies.isEmpty()) {
            throw new IllegalArgumentException("LoadBalance strategies must not be empty");
        }
        Map<LoadBalanceEnum, RedisLoadBalanceStrategy> map = new EnumMap<>(LoadBalanceEnum.class);
        for (RedisLoadBalanceStrategy strategy : strategies) {
            LoadBalanceEnum type = Objects.requireNonNull(strategy.supportType(), "Strategy supportType must not be null");
            RedisLoadBalanceStrategy existing = map.put(type, strategy);
            if (existing != null) {
                throw new IllegalStateException("Duplicate load balance strategy registered for type: " + type);
            }
        }
        this.strategyMap = Collections.unmodifiableMap(map);
    }

    /**
     * 获取指定类型对应的负载均衡策略，未传入时默认使用轮询策略。
     *
     * @param type 负载均衡枚举类型，{@link LoadBalanceEnum}
     * @return 对应策略实现
     */
    public RedisLoadBalanceStrategy getRequiredStrategy(LoadBalanceEnum type) {
        LoadBalanceEnum targetType = type == null ? LoadBalanceEnum.round_robin : type;
        RedisLoadBalanceStrategy strategy = strategyMap.get(targetType);
        if (strategy == null) {
            throw new IllegalArgumentException("Unsupported load balance strategy: " + targetType);
        }
        return strategy;
    }
}
