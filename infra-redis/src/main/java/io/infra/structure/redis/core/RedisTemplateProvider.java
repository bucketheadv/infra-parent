package io.infra.structure.redis.core;

import io.infra.structure.redis.cluster.core.JedisClusterTemplate;
import io.infra.structure.redis.replication.core.JedisTemplate;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.util.Assert;

import java.util.Map;
import java.util.Objects;

/**
 * 对动态注册的 Redis 模板提供类型安全的统一访问入口。
 */
public class RedisTemplateProvider {
    /**
     * Spring Bean 工厂
     */
    private final ListableBeanFactory beanFactory;

    public RedisTemplateProvider(ListableBeanFactory beanFactory) {
        this.beanFactory = Objects.requireNonNull(beanFactory, "beanFactory must not be null");
    }

    /**
     * 获取全部已注册的主从 {@link JedisTemplate} 实例。
     *
     * @return Bean 名称与实例映射
     */
    public Map<String, JedisTemplate> jedisTemplates() {
        return beanFactory.getBeansOfType(JedisTemplate.class);
    }

    /**
     * 获取全部已注册的集群 {@link JedisClusterTemplate} 实例。
     *
     * @return Bean 名称与实例映射
     */
    public Map<String, JedisClusterTemplate> jedisClusterTemplates() {
        return beanFactory.getBeansOfType(JedisClusterTemplate.class);
    }

    /**
     * 获取主 {@link JedisTemplate} 实例。
     *
     * @return 主 JedisTemplate 实例
     */
    public JedisTemplate primaryJedisTemplate() {
        return getPrimaryBean(JedisTemplate.class);
    }

    /**
     * 获取主 {@link JedisClusterTemplate} 实例。
     *
     * @return 主 JedisClusterTemplate 实例
     */
    public JedisClusterTemplate primaryJedisClusterTemplate() {
        return getPrimaryBean(JedisClusterTemplate.class);
    }

    /**
     * 按配置键名或完整 Bean 名称获取 {@link JedisTemplate} 实例。
     *
     * @param templateName 配置键名（如 main）或完整 Bean 名（如 mainJedisTemplate）
     * @return 对应的 JedisTemplate 实例
     */
    public JedisTemplate jedisTemplate(String templateName) {
        Assert.hasText(templateName, "templateName must not be blank");
        String beanName = resolveBeanName(templateName, JedisTemplate.class);
        return getBean(beanName, JedisTemplate.class);
    }

    /**
     * 按配置键名或完整 Bean 名称获取 {@link JedisClusterTemplate} 实例。
     *
     * @param templateName 配置键名（如 order）或完整 Bean 名（如 orderJedisClusterTemplate）
     * @return 对应的 JedisClusterTemplate 实例
     */
    public JedisClusterTemplate jedisClusterTemplate(String templateName) {
        Assert.hasText(templateName, "templateName must not be blank");
        String beanName = resolveBeanName(templateName, JedisClusterTemplate.class);
        return getBean(beanName, JedisClusterTemplate.class);
    }

    private String resolveBeanName(String templateName, Class<?> beanType) {
        String trimmed = templateName.trim();
        String suffix = beanType.getSimpleName();
        return trimmed.endsWith(suffix) ? trimmed : trimmed + suffix;
    }

    private <T> T getPrimaryBean(Class<T> beanType) {
        try {
            return beanFactory.getBean(beanType);
        } catch (NoSuchBeanDefinitionException e) {
            throw new IllegalArgumentException("Primary redis template bean not found for type: " + beanType.getSimpleName(), e);
        }
    }

    private <T> T getBean(String beanName, Class<T> beanType) {
        try {
            return beanFactory.getBean(beanName, beanType);
        } catch (NoSuchBeanDefinitionException e) {
            throw new IllegalArgumentException("Redis template bean not found: " + beanName, e);
        }
    }
}
