package io.infra.structure.redis.factory;

import io.infra.structure.redis.cluster.core.JedisClusterTemplate;
import io.infra.structure.redis.properties.RedisClusterNodeProperties;
import io.infra.structure.redis.properties.RedisClusterProperties;
import io.infra.structure.redis.properties.RedisProperties;
import io.infra.structure.redis.properties.RedisTemplateConfig;
import io.infra.structure.redis.replication.core.DefaultJedisTemplate;
import io.infra.structure.redis.replication.topology.RedisEndpoint;
import io.infra.structure.redis.replication.topology.RedisNodeGroup;
import io.infra.structure.redis.replication.topology.RedisTemplateTopology;
import io.infra.structure.redis.replication.strategy.RedisLoadBalanceRegistry;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import redis.clients.jedis.HostAndPort;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Redis 模板实例工厂，在 Bean 实际初始化阶段完成参数校验、拓扑装配与模板实例创建。
 *
 * @author codex
 */
@Slf4j
public class RedisTemplateFactory {
    /**
     * 默认主从节点组名称
     */
    private static final String DEFAULT_NODE_GROUP = "default";

    /**
     * Jedis 连接池与客户端工厂
     */
    private final JedisClientFactory clientFactory;

    /**
     * 共享负载均衡策略注册表
     */
    private final RedisLoadBalanceRegistry loadBalanceRegistry;

    public RedisTemplateFactory() {
        this(new JedisClientFactory(), new RedisLoadBalanceRegistry());
    }

    public RedisTemplateFactory(JedisClientFactory clientFactory, RedisLoadBalanceRegistry loadBalanceRegistry) {
        this.clientFactory = Objects.requireNonNull(clientFactory, "clientFactory must not be null");
        this.loadBalanceRegistry = Objects.requireNonNull(loadBalanceRegistry, "loadBalanceRegistry must not be null");
    }

    /**
     * 启动前快速校验模板配置合法性，避免配置错误延迟到请求期才暴露。
     *
     * @param templateKey 模板配置键名
     * @param config      模板配置对象
     */
    public void validateTemplateConfig(String templateKey, RedisTemplateConfig config) {
        if (config == null) {
            throw new IllegalStateException("Redis template config must not be null for key: " + templateKey);
        }
        if (config.getMode() == RedisTemplateConfig.Mode.cluster) {
            validateClusterConfig(templateKey, config.getCluster());
            return;
        }
        validateReplicationMaster(templateKey, config.getMaster());
    }

    /**
     * 创建主从模式 {@link DefaultJedisTemplate} 实例。
     *
     * @param beanName Spring Bean 名称
     * @param config   模板配置
     * @return 主从模板实例
     */
    public DefaultJedisTemplate createReplicationTemplate(String beanName, RedisTemplateConfig config) {
        validateReplicationMaster(beanName, config.getMaster());
        RedisTemplateTopology topology = buildTopology(config);
        return new DefaultJedisTemplate(beanName, topology, loadBalanceRegistry);
    }

    /**
     * 创建集群模式 {@link JedisClusterTemplate} 实例。
     *
     * @param beanName Spring Bean 名称
     * @param config   模板配置
     * @return 集群模板实例
     */
    public JedisClusterTemplate createClusterTemplate(String beanName, RedisTemplateConfig config) {
        RedisClusterProperties clusterConfig = config.getCluster();
        validateClusterConfig(beanName, clusterConfig);
        Set<HostAndPort> clusterNodes = buildClusterNodes(clusterConfig);
        RedisProperties clientProperties = clusterConfig.getClient();
        return new JedisClusterTemplate(
                beanName,
                clusterNodes,
                clientFactory.buildClusterClientConfig(clusterConfig),
                clusterConfig.getMaxAttempts(),
                clientFactory.buildClusterPoolConfig(clientProperties),
                toPositiveDuration(clusterConfig.getTopologyRefreshPeriodMillis()),
                toPositiveDuration(clusterConfig.getMaxTotalRetriesDurationMillis())
        );
    }

    private void validateReplicationMaster(String templateKey, RedisProperties master) {
        if (master == null || StringUtils.isBlank(master.getHost())) {
            throw new IllegalStateException("Redis replication master host must not be blank for template: " + templateKey);
        }
    }

    private void validateClusterConfig(String templateKey, RedisClusterProperties cluster) {
        if (cluster == null || cluster.getNodes() == null || cluster.getNodes().isEmpty()) {
            throw new IllegalStateException("Redis cluster template must configure at least one cluster node: " + templateKey);
        }
        if (!hasValidClusterNode(cluster.getNodes())) {
            throw new IllegalStateException("Redis cluster template must configure at least one valid cluster host: " + templateKey);
        }
        if (cluster.getClient() != null && cluster.getClient().getDb() != 0) {
            log.warn("Redis Cluster 不支持多库 SELECT，已忽略 template [{}] 的 db={} 配置并强制使用 db=0",
                    templateKey, cluster.getClient().getDb());
        }
    }

    private boolean hasValidClusterNode(List<RedisClusterNodeProperties> nodes) {
        for (RedisClusterNodeProperties node : nodes) {
            if (node != null && StringUtils.isNotBlank(node.getHost())) {
                return true;
            }
        }
        return false;
    }

    private Duration toPositiveDuration(long millis) {
        return millis > 0 ? Duration.ofMillis(millis) : null;
    }

    private RedisTemplateTopology buildTopology(RedisTemplateConfig config) {
        RedisEndpoint master = buildEndpoint(config.getMaster(), true);
        List<RedisEndpoint> slaves = new ArrayList<>();
        for (RedisProperties slave : config.getSlaves()) {
            if (slave == null || StringUtils.isBlank(slave.getHost())) {
                continue;
            }
            slaves.add(buildEndpoint(slave, false));
        }
        return new RedisTemplateTopology(
                config.getLoadBalance(),
                config.getReadPreference(),
                config.getMaxAttempts(),
                config.getRetryIntervalMillis(),
                config.getFailoverCooldownMillis(),
                config.isProbeOnRecover(),
                List.of(new RedisNodeGroup(DEFAULT_NODE_GROUP, master, slaves))
        );
    }

    private RedisEndpoint buildEndpoint(RedisProperties properties, boolean master) {
        String address = properties.getHost() + ":" + properties.getPort();
        return new RedisEndpoint(
                DEFAULT_NODE_GROUP,
                address,
                master,
                clientFactory.buildConnectionPool(properties),
                properties.getWeight()
        );
    }

    private Set<HostAndPort> buildClusterNodes(RedisClusterProperties clusterConfig) {
        Set<HostAndPort> clusterNodes = new LinkedHashSet<>();
        for (RedisClusterNodeProperties node : clusterConfig.getNodes()) {
            if (node == null || StringUtils.isBlank(node.getHost())) {
                continue;
            }
            clusterNodes.add(new HostAndPort(node.getHost(), node.getPort()));
        }
        if (clusterNodes.isEmpty()) {
            throw new IllegalStateException("Redis cluster template must configure at least one valid cluster host");
        }
        return clusterNodes;
    }
}
