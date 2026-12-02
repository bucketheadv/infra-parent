package io.infra.structure.redis.factory;

import io.infra.structure.redis.autoconfiguration.InfraRedisAutoConfiguration;
import io.infra.structure.redis.cluster.core.JedisClusterTemplate;
import io.infra.structure.redis.properties.RedisClusterNodeProperties;
import io.infra.structure.redis.properties.RedisClusterProperties;
import io.infra.structure.redis.properties.RedisConfig;
import io.infra.structure.redis.properties.RedisProperties;
import io.infra.structure.redis.properties.RedisTemplateConfig;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import redis.clients.jedis.DefaultJedisClientConfig;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class RedisClusterFactoryTest {

    @Test
    void shouldForceDatabaseZeroAndApplyAclSslAndReadOnlyForCluster() {
        RedisClusterProperties cluster = new RedisClusterProperties();
        cluster.setReadOnlyReplicas(true);
        RedisProperties client = cluster.getClient();
        client.setUsername("  cluster-user ");
        client.setPassword("cluster-secret");
        client.setSsl(true);
        client.setDb(6);
        client.setClientName("order-cluster");

        JedisClientFactory factory = new JedisClientFactory();
        DefaultJedisClientConfig clientConfig = factory.buildClusterClientConfig(cluster);

        assertEquals(0, clientConfig.getDatabase());
        assertEquals("cluster-user", clientConfig.getUser());
        assertEquals("cluster-secret", clientConfig.getPassword());
        assertTrue(clientConfig.isSsl());
        assertTrue(clientConfig.isReadOnlyForRedisClusterReplicas());
        assertEquals("order-cluster", clientConfig.getClientName());
    }

    @Test
    void shouldPreserveDatabaseAndSkipEmptyUsernameForReplicationClient() {
        RedisProperties properties = new RedisProperties();
        properties.setUsername("   ");
        properties.setPassword("rep-secret");
        properties.setSsl(true);
        properties.setDb(3);

        JedisClientFactory factory = new JedisClientFactory();
        DefaultJedisClientConfig clientConfig = factory.buildClientConfig(properties);

        assertEquals(3, clientConfig.getDatabase());
        assertNull(clientConfig.getUser());
        assertEquals("rep-secret", clientConfig.getPassword());
        assertTrue(clientConfig.isSsl());
        assertFalse(clientConfig.isReadOnlyForRedisClusterReplicas());
    }

    @Test
    void shouldFailFastWhenClusterNodesAreMissingOrBlank() {
        RedisTemplateFactory factory = new RedisTemplateFactory();

        RedisTemplateConfig emptyConfig = new RedisTemplateConfig();
        emptyConfig.setMode(RedisTemplateConfig.Mode.cluster);
        assertThrows(IllegalStateException.class, () -> factory.validateTemplateConfig("emptyCluster", emptyConfig));

        RedisClusterNodeProperties blankNode = new RedisClusterNodeProperties();
        blankNode.setHost("   ");
        blankNode.setPort(7001);
        emptyConfig.getCluster().getNodes().add(blankNode);
        assertThrows(IllegalStateException.class, () -> factory.validateTemplateConfig("blankCluster", emptyConfig));
    }

    @Test
    void shouldValidateValidClusterConfigWithNonZeroDbSafely() {
        RedisTemplateFactory factory = new RedisTemplateFactory();
        RedisTemplateConfig config = new RedisTemplateConfig();
        config.setMode(RedisTemplateConfig.Mode.cluster);
        config.getCluster().getClient().setDb(2);

        RedisClusterNodeProperties node = new RedisClusterNodeProperties();
        node.setHost("127.0.0.1");
        node.setPort(7001);
        config.getCluster().getNodes().add(node);

        assertEquals(30_000L, config.getCluster().getTopologyRefreshPeriodMillis());
        assertEquals(0L, config.getCluster().getMaxTotalRetriesDurationMillis());
        assertFalse(config.getCluster().isReadOnlyReplicas());
        assertDoesNotThrow(() -> factory.validateTemplateConfig("order", config));
    }

    @Test
    void shouldBindAllNewClusterPropertiesInAutoConfiguration() {
        JedisClusterTemplate mockClusterTemplate = mock(JedisClusterTemplate.class);
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(InfraRedisAutoConfiguration.class))
                .withBean("orderJedisClusterTemplate", JedisClusterTemplate.class, () -> mockClusterTemplate)
                .withPropertyValues(
                        "infra.redis.enabled=true",
                        "infra.redis.primary=order",
                        "infra.redis.template.order.mode=cluster",
                        "infra.redis.template.order.cluster.nodes[0].host=127.0.0.1",
                        "infra.redis.template.order.cluster.nodes[0].port=7001",
                        "infra.redis.template.order.cluster.client.username=acl-user",
                        "infra.redis.template.order.cluster.client.password=acl-pass",
                        "infra.redis.template.order.cluster.client.ssl=true",
                        "infra.redis.template.order.cluster.topologyRefreshPeriodMillis=15000",
                        "infra.redis.template.order.cluster.maxTotalRetriesDurationMillis=8000",
                        "infra.redis.template.order.cluster.readOnlyReplicas=true"
                )
                .run(context -> {
                    assertTrue(context.containsBeanDefinition("orderJedisClusterTemplate"));
                    assertSame(mockClusterTemplate, context.getBean("orderJedisClusterTemplate", JedisClusterTemplate.class));
                    RedisConfig redisConfig = context.getBean(RedisConfig.class);
                    RedisClusterProperties cluster = redisConfig.getTemplate().get("order").getCluster();
                    assertEquals("acl-user", cluster.getClient().getUsername());
                    assertEquals("acl-pass", cluster.getClient().getPassword());
                    assertTrue(cluster.getClient().isSsl());
                    assertEquals(15_000L, cluster.getTopologyRefreshPeriodMillis());
                    assertEquals(8_000L, cluster.getMaxTotalRetriesDurationMillis());
                    assertTrue(cluster.isReadOnlyReplicas());
                });
    }
}
