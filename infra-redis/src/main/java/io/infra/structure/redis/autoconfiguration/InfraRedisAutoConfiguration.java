package io.infra.structure.redis.autoconfiguration;

import io.infra.structure.core.tool.BinderTool;
import io.infra.structure.redis.constants.Const;
import io.infra.structure.redis.core.RedisTemplateProvider;
import io.infra.structure.redis.definition.RedisBeanDefinitionRegistry;
import io.infra.structure.redis.properties.RedisConfig;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import redis.clients.jedis.Jedis;

/**
 * infra-redis 自动装配配置类。
 *
 * @author sven
 * Created on 2022/1/14 10:25 下午
 */
@ConditionalOnClass(Jedis.class)
@ConditionalOnProperty(prefix = Const.configPrefix, value = "enabled", havingValue = "true")
@AutoConfiguration(beforeName = "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration")
public class InfraRedisAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public static RedisBeanDefinitionRegistry redisDefinitionRegistry() {
        return new RedisBeanDefinitionRegistry();
    }

    @Bean
    @ConditionalOnMissingBean
    public RedisConfig redisConfig(Environment env) {
        return BinderTool.bind(env, Const.configPrefix, RedisConfig.class);
    }

    @Bean
    @ConditionalOnMissingBean
    public RedisTemplateProvider redisTemplateProvider(ListableBeanFactory beanFactory) {
        return new RedisTemplateProvider(beanFactory);
    }
}
