package io.infra.structure.redis.properties;

import lombok.Data;
import io.infra.structure.redis.constants.Const;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * infra-redis 模块全局配置属性。
 *
 * @author sven
 * Created on 2022/1/14 10:35 下午
 */
@Data
@ConfigurationProperties(prefix = Const.configPrefix)
public class RedisConfig {
    /**
     * 是否启用redis
     */
    private boolean enabled = false;

    /**
     * 主redis实例名称
     */
    private String primary = "";

    /**
     * 配置模板映射
     */
    private Map<String, RedisTemplateConfig> template = new LinkedHashMap<>();
}
