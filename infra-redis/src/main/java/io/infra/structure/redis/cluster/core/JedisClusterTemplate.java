package io.infra.structure.redis.cluster.core;

import lombok.Getter;
import org.apache.commons.pool2.impl.GenericObjectPoolConfig;
import redis.clients.jedis.ClusterCommandObjects;
import redis.clients.jedis.ClusterPipeline;
import redis.clients.jedis.CommandFlagsRegistry;
import redis.clients.jedis.CommandObject;
import redis.clients.jedis.Connection;
import redis.clients.jedis.ConnectionPool;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.JedisClientConfig;
import redis.clients.jedis.RedisProtocol;
import redis.clients.jedis.StaticCommandFlagsRegistry;
import redis.clients.jedis.UnifiedJedis;
import redis.clients.jedis.executors.ClusterCommandExecutor;
import redis.clients.jedis.params.MSetExParams;
import redis.clients.jedis.providers.ClusterConnectionProvider;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Redis Cluster 模板，基于 Jedis 8 {@link UnifiedJedis} 与 {@link ClusterCommandExecutor} 实现，
 * 替代已过时的 {@code JedisCluster}。
 *
 * @author codex
 */
@Getter
public class JedisClusterTemplate extends UnifiedJedis {
    /**
     * template 名称
     */
    private final String name;

    /**
     * 集群连接提供器
     */
    private final ClusterConnectionProvider clusterProvider;

    /**
     * 集群命令执行器
     */
    private final ClusterCommandExecutor clusterExecutor;

    public JedisClusterTemplate(String name,
                                Set<HostAndPort> clusterNodes,
                                JedisClientConfig clientConfig,
                                int maxAttempts,
                                GenericObjectPoolConfig<Connection> poolConfig) {
        this(name, clusterNodes, clientConfig, maxAttempts, poolConfig, null, null);
    }

    public JedisClusterTemplate(String name,
                                Set<HostAndPort> clusterNodes,
                                JedisClientConfig clientConfig,
                                int maxAttempts,
                                GenericObjectPoolConfig<Connection> poolConfig,
                                Duration topologyRefreshPeriod,
                                Duration maxTotalRetriesDuration) {
        this(name,
                createConnectionProvider(clusterNodes, clientConfig, poolConfig, topologyRefreshPeriod),
                clientConfig,
                maxAttempts,
                maxTotalRetriesDuration,
                StaticCommandFlagsRegistry.registry());
    }

    private JedisClusterTemplate(String name,
                                 ClusterConnectionProvider clusterProvider,
                                 JedisClientConfig clientConfig,
                                 int maxAttempts,
                                 Duration maxTotalRetriesDuration,
                                 CommandFlagsRegistry commandFlagsRegistry) {
        this(name,
                clusterProvider,
                new ClusterCommandExecutor(
                        clusterProvider,
                        Math.max(maxAttempts, 1),
                        resolveMaxTotalRetriesDuration(clientConfig, maxAttempts, maxTotalRetriesDuration),
                        commandFlagsRegistry
                ),
                clientConfig);
    }

    private JedisClusterTemplate(String name,
                                 ClusterConnectionProvider clusterProvider,
                                 ClusterCommandExecutor clusterExecutor,
                                 JedisClientConfig clientConfig) {
        super(clusterExecutor, clusterProvider, clientConfig, null);
        this.name = Objects.requireNonNull(name, "name must not be null");
        this.clusterProvider = clusterProvider;
        this.clusterExecutor = clusterExecutor;
    }

    private static ClusterConnectionProvider createConnectionProvider(Set<HostAndPort> clusterNodes,
                                                                      JedisClientConfig clientConfig,
                                                                      GenericObjectPoolConfig<Connection> poolConfig,
                                                                      Duration topologyRefreshPeriod) {
        if (isPositiveDuration(topologyRefreshPeriod)) {
            return new ClusterConnectionProvider(clusterNodes, clientConfig, poolConfig, topologyRefreshPeriod);
        }
        return new ClusterConnectionProvider(clusterNodes, clientConfig, poolConfig);
    }

    private static Duration resolveMaxTotalRetriesDuration(JedisClientConfig clientConfig,
                                                           int maxAttempts,
                                                           Duration configuredDuration) {
        if (isPositiveDuration(configuredDuration)) {
            return configuredDuration;
        }
        long socketTimeout = Math.max(clientConfig.getSocketTimeoutMillis(), 1);
        return Duration.ofMillis(socketTimeout * Math.max(maxAttempts, 1));
    }

    private static boolean isPositiveDuration(Duration duration) {
        return duration != null && !duration.isZero() && !duration.isNegative();
    }

    @Override
    protected ClusterCommandObjects newCommandObjects(RedisProtocol protocol) {
        return new ClusterCommandObjects(protocol);
    }

    /**
     * 获取当前集群拓扑中的所有节点连接池。
     *
     * @return 节点地址与连接池映射
     */
    public Map<String, ConnectionPool> getClusterNodes() {
        return clusterProvider.getNodes();
    }

    /**
     * 根据槽位号获取对应主节点连接。
     *
     * @param slot 哈希槽位号
     * @return 对应分片连接
     */
    public Connection getConnectionFromSlot(int slot) {
        return clusterProvider.getConnectionFromSlot(slot);
    }

    /**
     * 手动刷新集群槽位拓扑缓存。
     */
    public void refreshClusterTopology() {
        clusterProvider.renewSlotCache();
    }

    /**
     * 创建支持集群多槽批处理的管道对象。
     *
     * @return 集群管道对象
     */
    @Override
    public ClusterPipeline pipelined() {
        return new ClusterPipeline(clusterProvider, clusterCommandObjects());
    }

    /**
     * 将只读命令发送至从节点副本执行。
     *
     * @param commandObject 命令对象
     * @param <T>           返回值类型
     * @return 命令执行结果
     */
    public <T> T executeCommandToReplica(CommandObject<T> commandObject) {
        return clusterExecutor.executeCommandToReplica(commandObject);
    }

    /**
     * 将命令广播至集群所有节点执行。
     *
     * @param commandObject 命令对象
     * @param <T>           返回值类型
     * @return 命令执行结果
     */
    public <T> T broadcastCommand(CommandObject<T> commandObject) {
        return clusterExecutor.broadcastCommand(commandObject, true);
    }

    @Override
    public long del(String... keys) {
        return executeMultiShard(clusterCommandObjects().delMultiShard(keys));
    }

    @Override
    public long del(byte[]... keys) {
        return executeMultiShard(clusterCommandObjects().delMultiShard(keys));
    }

    @Override
    public long exists(String... keys) {
        return executeMultiShard(clusterCommandObjects().existsMultiShard(keys));
    }

    @Override
    public long exists(byte[]... keys) {
        return executeMultiShard(clusterCommandObjects().existsMultiShard(keys));
    }

    @Override
    public List<String> mget(String... keys) {
        return executeMultiShard(clusterCommandObjects().mgetMultiShard(keys));
    }

    @Override
    public List<byte[]> mget(byte[]... keys) {
        return executeMultiShard(clusterCommandObjects().mgetMultiShard(keys));
    }

    @Override
    public String mset(String... keysvalues) {
        return executeMultiShard(clusterCommandObjects().msetMultiShard(keysvalues));
    }

    @Override
    public String mset(byte[]... keysvalues) {
        return executeMultiShard(clusterCommandObjects().msetMultiShard(keysvalues));
    }

    @Override
    public long touch(String... keys) {
        return executeMultiShard(clusterCommandObjects().touchMultiShard(keys));
    }

    @Override
    public long touch(byte[]... keys) {
        return executeMultiShard(clusterCommandObjects().touchMultiShard(keys));
    }

    @Override
    public long unlink(String... keys) {
        return executeMultiShard(clusterCommandObjects().unlinkMultiShard(keys));
    }

    @Override
    public long unlink(byte[]... keys) {
        return executeMultiShard(clusterCommandObjects().unlinkMultiShard(keys));
    }

    @Override
    public boolean msetex(MSetExParams params, String... keysvalues) {
        return executeMultiShard(clusterCommandObjects().msetexMultiShard(params, keysvalues));
    }

    @Override
    public boolean msetex(MSetExParams params, byte[]... keysvalues) {
        return executeMultiShard(clusterCommandObjects().msetexMultiShard(params, keysvalues));
    }

    private ClusterCommandObjects clusterCommandObjects() {
        return (ClusterCommandObjects) commandObjects;
    }

    private <T> T executeMultiShard(List<CommandObject<T>> commands) {
        return clusterExecutor.executeMultiShardCommand(commands);
    }
}
