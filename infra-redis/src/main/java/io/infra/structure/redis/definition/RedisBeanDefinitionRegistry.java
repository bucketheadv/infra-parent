package io.infra.structure.redis.definition;

import io.infra.structure.core.tool.BinderTool;
import io.infra.structure.redis.cluster.core.JedisClusterTemplate;
import io.infra.structure.redis.constants.Const;
import io.infra.structure.redis.factory.RedisTemplateFactory;
import io.infra.structure.redis.properties.RedisConfig;
import io.infra.structure.redis.properties.RedisTemplateConfig;
import io.infra.structure.redis.replication.core.DefaultJedisTemplate;
import io.infra.structure.redis.replication.core.JedisTemplate;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.NonNull;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;

import java.util.Map;

/**
 * Redis 动态模板 Bean 定义注册器，在注册期完成配置绑定校验与延迟实例供应绑定，
 * 避免过早实例化配置 Bean 或连接池引发 Spring 生命周期冲突。
 *
 * @author sven
 * Created on 2022/1/14 10:51 下午
 */
@Slf4j
public class RedisBeanDefinitionRegistry implements BeanDefinitionRegistryPostProcessor, EnvironmentAware {
    /**
     * 模板延迟创建工厂
     */
    private final RedisTemplateFactory templateFactory;

    /**
     * 显式传入的 Redis 配置（用于单元测试或兼容手工构造）
     */
    private final RedisConfig explicitConfig;

    /**
     * Spring 环境对象
     */
    private Environment environment;

    public RedisBeanDefinitionRegistry() {
        this(null, new RedisTemplateFactory());
    }

    public RedisBeanDefinitionRegistry(RedisConfig explicitConfig) {
        this(explicitConfig, new RedisTemplateFactory());
    }

    public RedisBeanDefinitionRegistry(RedisConfig explicitConfig, RedisTemplateFactory templateFactory) {
        this.explicitConfig = explicitConfig;
        this.templateFactory = templateFactory;
    }

    @Override
    public void setEnvironment(@NonNull Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanDefinitionRegistry(@NonNull BeanDefinitionRegistry registry) throws BeansException {
        RedisConfig redisConfig = resolveRedisConfig();
        if (redisConfig == null || redisConfig.getTemplate() == null || redisConfig.getTemplate().isEmpty()) {
            log.warn("infra.redis 已启用但未配置任何 template 数据源");
            return;
        }
        Map<String, RedisTemplateConfig> templates = redisConfig.getTemplate();
        String primaryReplicationKey = resolvePrimaryKeyByMode(templates, redisConfig.getPrimary(), false);
        String primaryClusterKey = resolvePrimaryKeyByMode(templates, redisConfig.getPrimary(), true);
        warnIfPrimaryNotFound(templates, redisConfig.getPrimary());

        for (Map.Entry<String, RedisTemplateConfig> entry : templates.entrySet()) {
            registerTemplateBean(registry, entry.getKey(), entry.getValue(), primaryReplicationKey, primaryClusterKey);
        }
        log.info("加载 redis 数据源 {} 个, replication primary=[{}], cluster primary=[{}]",
                templates.size(), primaryReplicationKey, primaryClusterKey);
    }

    @Override
    public void postProcessBeanFactory(@NonNull ConfigurableListableBeanFactory beanFactory) throws BeansException {
    }

    private RedisConfig resolveRedisConfig() {
        if (explicitConfig != null) {
            return explicitConfig;
        }
        if (environment == null) {
            throw new IllegalStateException("Environment must be injected before postProcessBeanDefinitionRegistry");
        }
        return BinderTool.bind(environment, Const.configPrefix, RedisConfig.class);
    }

    private void warnIfPrimaryNotFound(Map<String, RedisTemplateConfig> templates, String configuredPrimary) {
        if (StringUtils.isNotBlank(configuredPrimary) && !templates.containsKey(configuredPrimary)) {
            log.warn("infra.redis.primary=[{}] 未匹配到任何已配置 template，将按各模式首个数据源作为默认主数据源", configuredPrimary);
        }
    }

    private String resolvePrimaryKeyByMode(Map<String, RedisTemplateConfig> templates,
                                           String configuredPrimary,
                                           boolean clusterMode) {
        if (StringUtils.isNotBlank(configuredPrimary)) {
            RedisTemplateConfig target = templates.get(configuredPrimary);
            if (target != null && isClusterConfig(target) == clusterMode) {
                return configuredPrimary;
            }
        }
        for (Map.Entry<String, RedisTemplateConfig> entry : templates.entrySet()) {
            if (entry.getValue() != null && isClusterConfig(entry.getValue()) == clusterMode) {
                return entry.getKey();
            }
        }
        return null;
    }

    private void registerTemplateBean(BeanDefinitionRegistry registry,
                                      String templateKey,
                                      RedisTemplateConfig config,
                                      String primaryReplicationKey,
                                      String primaryClusterKey) {
        templateFactory.validateTemplateConfig(templateKey, config);
        if (isClusterConfig(config)) {
            String beanName = templateKey + JedisClusterTemplate.class.getSimpleName();
            boolean primary = templateKey.equals(primaryClusterKey);
            registerIfAbsent(registry, beanName, buildClusterDefinition(beanName, config, primary));
            return;
        }
        String beanName = templateKey + JedisTemplate.class.getSimpleName();
        boolean primary = templateKey.equals(primaryReplicationKey);
        registerIfAbsent(registry, beanName, buildReplicationDefinition(beanName, config, primary));
    }

    private boolean isClusterConfig(RedisTemplateConfig config) {
        return config.getMode() == RedisTemplateConfig.Mode.cluster;
    }

    private void registerIfAbsent(BeanDefinitionRegistry registry, String beanName, AbstractBeanDefinition definition) {
        if (registry.containsBeanDefinition(beanName)) {
            log.warn("检测到同名自定义 Redis Bean [{}]，跳过自动注册以保留自定义实现", beanName);
            return;
        }
        registry.registerBeanDefinition(beanName, definition);
        log.info("Bean: {} 注册成功", beanName);
    }

    private AbstractBeanDefinition buildReplicationDefinition(String beanName,
                                                              RedisTemplateConfig config,
                                                              boolean primary) {
        return BeanDefinitionBuilder
                .rootBeanDefinition(DefaultJedisTemplate.class, () -> templateFactory.createReplicationTemplate(beanName, config))
                .setPrimary(primary)
                .setDestroyMethodName("close")
                .getBeanDefinition();
    }

    private AbstractBeanDefinition buildClusterDefinition(String beanName,
                                                          RedisTemplateConfig config,
                                                          boolean primary) {
        return BeanDefinitionBuilder
                .rootBeanDefinition(JedisClusterTemplate.class, () -> templateFactory.createClusterTemplate(beanName, config))
                .setPrimary(primary)
                .setDestroyMethodName("close")
                .getBeanDefinition();
    }
}
