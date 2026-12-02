package io.infra.structure.redis.replication.routing;

import io.infra.structure.redis.properties.RedisTemplateConfig;
import io.infra.structure.redis.replication.strategy.RedisLoadBalanceRegistry;
import io.infra.structure.redis.replication.strategy.RedisLoadBalanceStrategy;
import io.infra.structure.redis.replication.topology.RedisEndpoint;
import io.infra.structure.redis.replication.topology.RedisTemplateTopology;
import org.apache.commons.collections4.CollectionUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 负责根据读写偏好和负载均衡策略注册表生成候选节点列表。
 *
 * @author codex
 */
public class RedisEndpointSelector {
    /**
     * template 拓扑信息
     */
    private final RedisTemplateTopology topology;

    /**
     * 负载均衡策略注册表
     */
    private final RedisLoadBalanceRegistry loadBalanceRegistry;

    /**
     * 主节点调度计数器
     */
    private final AtomicLong masterCounter = new AtomicLong(0);

    /**
     * 从节点调度计数器
     */
    private final AtomicLong replicaCounter = new AtomicLong(0);

    public RedisEndpointSelector(RedisTemplateTopology topology) {
        this(topology, new RedisLoadBalanceRegistry());
    }

    public RedisEndpointSelector(RedisTemplateTopology topology, RedisLoadBalanceRegistry loadBalanceRegistry) {
        this.topology = Objects.requireNonNull(topology, "topology must not be null");
        this.loadBalanceRegistry = Objects.requireNonNull(loadBalanceRegistry, "loadBalanceRegistry must not be null");
    }

    public List<RedisEndpoint> selectMasterCandidates() {
        return order(topology.getMasterEndpoints(), masterCounter);
    }

    public List<RedisEndpoint> selectReplicaCandidates() {
        List<RedisEndpoint> replicas = order(topology.getReplicaEndpoints(), replicaCounter);
        if (topology.getReadPreference() == RedisTemplateConfig.ReadPreference.replica && !replicas.isEmpty()) {
            return replicas;
        }
        return concat(replicas, selectMasterCandidates());
    }

    public List<RedisEndpoint> selectCandidates(boolean readOperation) {
        if (!readOperation) {
            return selectMasterCandidates();
        }
        RedisTemplateConfig.ReadPreference readPreference = topology.getReadPreference();
        if (readPreference == RedisTemplateConfig.ReadPreference.master) {
            return selectMasterCandidates();
        }
        List<RedisEndpoint> masters = selectMasterCandidates();
        List<RedisEndpoint> replicas = order(topology.getReplicaEndpoints(), replicaCounter);
        if (readPreference == RedisTemplateConfig.ReadPreference.master_preferred) {
            return concat(masters, replicas);
        }
        if (readPreference == RedisTemplateConfig.ReadPreference.replica) {
            return replicas.isEmpty() ? masters : replicas;
        }
        return concat(replicas, masters);
    }

    private List<RedisEndpoint> order(List<RedisEndpoint> endpoints, AtomicLong counter) {
        if (CollectionUtils.isEmpty(endpoints)) {
            return List.of();
        }
        if (endpoints.size() == 1) {
            return endpoints;
        }
        RedisLoadBalanceStrategy strategy = loadBalanceRegistry.getRequiredStrategy(topology.getLoadBalance());
        return strategy.order(new ArrayList<>(endpoints), counter);
    }

    private List<RedisEndpoint> concat(List<RedisEndpoint> first, List<RedisEndpoint> second) {
        List<RedisEndpoint> result = new ArrayList<>(first.size() + second.size());
        result.addAll(first);
        for (RedisEndpoint endpoint : second) {
            if (!result.contains(endpoint)) {
                result.add(endpoint);
            }
        }
        return result;
    }
}
