package io.infra.structure.redis.factory;

import io.infra.structure.redis.properties.RedisClusterProperties;
import io.infra.structure.redis.properties.RedisProperties;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.pool2.impl.GenericObjectPoolConfig;
import redis.clients.jedis.Connection;
import redis.clients.jedis.ConnectionPool;
import redis.clients.jedis.ConnectionPoolConfig;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;

/**
 * Jedis 客户端配置与底层连接池工厂，隔离 Jedis SDK 构造细节。
 *
 * @author codex
 */
public class JedisClientFactory {

    /**
     * 基于节点配置构建连接池。
     *
     * @param properties Redis 节点连接配置
     * @return Jedis 连接池
     */
    public ConnectionPool buildConnectionPool(RedisProperties properties) {
        HostAndPort hostAndPort = new HostAndPort(properties.getHost(), properties.getPort());
        return new ConnectionPool(hostAndPort, buildClientConfig(properties), buildConnectionPoolConfig(properties));
    }

    /**
     * 构建 Jedis 客户端连接配置，自动适配协议默认版本。
     *
     * @param properties Redis 节点连接配置
     * @return 客户端配置
     */
    public DefaultJedisClientConfig buildClientConfig(RedisProperties properties) {
        return newBaseClientBuilder(properties)
                .database(properties.getDb())
                .build();
    }

    /**
     * 构建 Redis Cluster 客户端连接配置：强制使用 db 0，并按需启用从节点 READONLY 模式。
     *
     * @param clusterConfig Redis Cluster 配置
     * @return 集群客户端配置
     */
    public DefaultJedisClientConfig buildClusterClientConfig(RedisClusterProperties clusterConfig) {
        RedisProperties clientProperties = clusterConfig != null && clusterConfig.getClient() != null
                ? clusterConfig.getClient()
                : new RedisProperties();
        DefaultJedisClientConfig.Builder builder = newBaseClientBuilder(clientProperties)
                .database(0);
        if (clusterConfig != null && clusterConfig.isReadOnlyReplicas()) {
            builder.readOnlyForRedisClusterReplicas();
        }
        return builder.build();
    }

    private DefaultJedisClientConfig.Builder newBaseClientBuilder(RedisProperties properties) {
        DefaultJedisClientConfig.Builder builder = DefaultJedisClientConfig.builder()
                .serverDefaultProtocol()
                .password(properties.getPassword())
                .clientName(properties.getClientName())
                .connectionTimeoutMillis(properties.getConnectionTimeoutMillis())
                .socketTimeoutMillis(properties.getSocketTimeoutMillis())
                .blockingSocketTimeoutMillis(properties.getBlockingSocketTimeoutMillis())
                .ssl(properties.isSsl());
        if (StringUtils.isNotBlank(properties.getUsername())) {
            builder.user(properties.getUsername().trim());
        }
        return builder;
    }

    /**
     * 构建 Redis Cluster 使用的连接池配置。
     *
     * @param properties Cluster 客户端公共配置
     * @return 通用连接池配置
     */
    public GenericObjectPoolConfig<Connection> buildClusterPoolConfig(RedisProperties properties) {
        GenericObjectPoolConfig<Connection> poolConfig = new GenericObjectPoolConfig<>();
        applyPoolConfig(poolConfig, properties);
        return poolConfig;
    }

    private ConnectionPoolConfig buildConnectionPoolConfig(RedisProperties properties) {
        ConnectionPoolConfig poolConfig = new ConnectionPoolConfig();
        applyPoolConfig(poolConfig, properties);
        return poolConfig;
    }

    private void applyPoolConfig(GenericObjectPoolConfig<?> poolConfig, RedisProperties properties) {
        poolConfig.setTestOnReturn(properties.isTestOnReturn());
        poolConfig.setTestOnBorrow(properties.isTestOnBorrow());
        poolConfig.setTestOnCreate(properties.isTestOnCreate());
        poolConfig.setTestWhileIdle(properties.isTestWhileIdle());
        poolConfig.setJmxEnabled(properties.isJmxEnabled());
        poolConfig.setJmxNameBase(properties.getJmxNameBase());
        poolConfig.setJmxNamePrefix(properties.getJmxNamePrefix());
        poolConfig.setMaxIdle(properties.getMaxIdle());
        poolConfig.setMaxTotal(properties.getMaxTotal());
        poolConfig.setMinIdle(properties.getMinIdle());
    }
}
