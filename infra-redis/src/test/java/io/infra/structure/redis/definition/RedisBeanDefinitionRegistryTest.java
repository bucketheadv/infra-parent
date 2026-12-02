package io.infra.structure.redis.definition;

import io.infra.structure.redis.autoconfiguration.InfraRedisAutoConfiguration;
import io.infra.structure.redis.cluster.core.JedisClusterTemplate;
import io.infra.structure.redis.constants.LoadBalanceEnum;
import io.infra.structure.redis.core.RedisTemplateProvider;
import io.infra.structure.redis.factory.RedisTemplateFactory;
import io.infra.structure.redis.properties.RedisClusterNodeProperties;
import io.infra.structure.redis.properties.RedisConfig;
import io.infra.structure.redis.properties.RedisTemplateConfig;
import io.infra.structure.redis.replication.core.DefaultJedisTemplate;
import io.infra.structure.redis.replication.core.JedisTemplate;
import io.infra.structure.redis.replication.strategy.RedisLoadBalanceRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisBeanDefinitionRegistryTest {

    @Test
    void shouldRegisterLazyBeanDefinitionsAndPreserveCustomBean() {
        RedisTemplateFactory mockFactory = mock(RedisTemplateFactory.class);
        DefaultJedisTemplate mainTemplate = mock(DefaultJedisTemplate.class);
        DefaultJedisTemplate customTemplate = mock(DefaultJedisTemplate.class);
        when(mockFactory.createReplicationTemplate(eq("mainJedisTemplate"), any()))
                .thenReturn(mainTemplate);

        RedisConfig config = new RedisConfig();
        RedisTemplateConfig mainConfig = new RedisTemplateConfig();
        mainConfig.getMaster().setHost("127.0.0.1");
        config.getTemplate().put("main", mainConfig);

        RedisTemplateConfig customConfig = new RedisTemplateConfig();
        customConfig.getMaster().setHost("127.0.0.1");
        customConfig.getMaster().setPort(6380);
        config.getTemplate().put("custom", customConfig);

        GenericApplicationContext context = new GenericApplicationContext();
        context.setEnvironment(new MockEnvironment());
        // 预先注册同名自定义 Bean，校验自动注册不会覆盖
        context.registerBean("customJedisTemplate", JedisTemplate.class, () -> customTemplate);

        RedisBeanDefinitionRegistry registry = new RedisBeanDefinitionRegistry(config, mockFactory);
        registry.postProcessBeanDefinitionRegistry(context);

        // 仅在注册阶段完成定义登记与校验，不触发连接池创建
        verify(mockFactory, never()).createReplicationTemplate(any(), any());
        BeanDefinition mainDef = context.getBeanDefinition("mainJedisTemplate");
        assertTrue(mainDef.isPrimary());
        assertEquals("close", mainDef.getDestroyMethodName());

        context.refresh();
        assertSame(mainTemplate, context.getBean("mainJedisTemplate", JedisTemplate.class));
        assertSame(customTemplate, context.getBean("customJedisTemplate", JedisTemplate.class));
        context.close();
    }

    @Test
    void shouldResolvePrimaryPerModeAndSupportAutoConfiguration() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(InfraRedisAutoConfiguration.class))
                .withPropertyValues(
                        "infra.redis.enabled=true",
                        "infra.redis.primary=main",
                        "infra.redis.template.main.master.host=127.0.0.1",
                        "infra.redis.template.main.master.port=6379",
                        "infra.redis.template.backup.master.host=127.0.0.1",
                        "infra.redis.template.backup.master.port=6380"
                )
                .run(context -> {
                    assertTrue(context.containsBeanDefinition("mainJedisTemplate"));
                    assertTrue(context.containsBeanDefinition("backupJedisTemplate"));
                    assertTrue(context.getBeanFactory().getBeanDefinition("mainJedisTemplate").isPrimary());
                    assertFalse(context.getBeanFactory().getBeanDefinition("backupJedisTemplate").isPrimary());

                    RedisTemplateProvider provider = context.getBean(RedisTemplateProvider.class);
                    assertNotNull(provider);
                    RedisConfig redisConfig = context.getBean(RedisConfig.class);
                    assertEquals("main", redisConfig.getPrimary());
                });
    }

    @Test
    void shouldFailFastWhenMasterHostMissing() {
        RedisTemplateFactory factory = new RedisTemplateFactory();
        RedisTemplateConfig invalidConfig = new RedisTemplateConfig();
        assertThrows(IllegalStateException.class, () -> factory.validateTemplateConfig("broken", invalidConfig));
    }

    @Test
    void shouldParseLoadBalanceEnumSafelyAndExposeAllStrategies() {
        assertEquals(LoadBalanceEnum.weight_round_robin, LoadBalanceEnum.of(" WEIGHT_ROUND_ROBIN "));
        assertNull(LoadBalanceEnum.of("unknown_strategy"));
        assertNull(LoadBalanceEnum.of("  "));

        RedisLoadBalanceRegistry registry = new RedisLoadBalanceRegistry();
        for (LoadBalanceEnum item : LoadBalanceEnum.values()) {
            assertEquals(item, registry.getRequiredStrategy(item).supportType());
        }
        assertEquals(LoadBalanceEnum.round_robin, registry.getRequiredStrategy(null).supportType());
    }

    @Test
    void shouldSelectPrimaryIndependentlyForReplicationAndClusterModes() {
        RedisTemplateFactory mockFactory = mock(RedisTemplateFactory.class);
        RedisConfig config = new RedisConfig();
        config.setPrimary("main");

        RedisTemplateConfig mainRep = new RedisTemplateConfig();
        mainRep.getMaster().setHost("127.0.0.1");
        config.getTemplate().put("main", mainRep);

        RedisTemplateConfig orderCluster = new RedisTemplateConfig();
        orderCluster.setMode(RedisTemplateConfig.Mode.cluster);
        RedisClusterNodeProperties orderNode = new RedisClusterNodeProperties();
        orderNode.setHost("127.0.0.1");
        orderNode.setPort(7001);
        orderCluster.getCluster().getNodes().add(orderNode);
        config.getTemplate().put("order", orderCluster);

        RedisTemplateConfig logCluster = new RedisTemplateConfig();
        logCluster.setMode(RedisTemplateConfig.Mode.cluster);
        RedisClusterNodeProperties logNode = new RedisClusterNodeProperties();
        logNode.setHost("127.0.0.1");
        logNode.setPort(7002);
        logCluster.getCluster().getNodes().add(logNode);
        config.getTemplate().put("log", logCluster);

        GenericApplicationContext context = new GenericApplicationContext();
        context.setEnvironment(new MockEnvironment());
        RedisBeanDefinitionRegistry registry = new RedisBeanDefinitionRegistry(config, mockFactory);
        registry.postProcessBeanDefinitionRegistry(context);

        assertTrue(context.getBeanDefinition("main" + JedisTemplate.class.getSimpleName()).isPrimary());
        assertTrue(context.getBeanDefinition("order" + JedisClusterTemplate.class.getSimpleName()).isPrimary());
        assertFalse(context.getBeanDefinition("log" + JedisClusterTemplate.class.getSimpleName()).isPrimary());
        verify(mockFactory, never()).createClusterTemplate(any(), any());
    }
}
