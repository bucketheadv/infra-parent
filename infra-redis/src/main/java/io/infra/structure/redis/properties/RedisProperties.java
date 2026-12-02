package io.infra.structure.redis.properties;

import io.infra.structure.redis.constants.LoadBalanceEnum;
import lombok.Data;

/**
 * @author sven
 * Created on 2022/1/14 10:28 下午
 */
@Data
public class RedisProperties {
    /**
     * host
     */
    private String host;
    /**
     * 端口
     */
    private int port = 6379;
    /**
     * Redis 6+ ACL 用户名（可选）
     */
    private String username;
    /**
     * 密码
     */
    private String password;
    /**
     * 是否启用 SSL/TLS 连接
     */
    private boolean ssl = false;
    /**
     * 数据库
     */
    private int db = 0;

    /**
     * 连接超时时间，单位毫秒
     */
    private int connectionTimeoutMillis = 2000;

    /**
     * 读写超时时间，单位毫秒
     */
    private int socketTimeoutMillis = 2000;

    /**
     * 阻塞命令超时时间，单位毫秒
     */
    private int blockingSocketTimeoutMillis = 2000;

    /**
     * 连接建立失败后是否继续重试由上层控制
     */
    private String clientName;

    /**
     * 线程池最大线程数
     */
    private int maxTotal = 8;
    /**
     * 线程池最大闲置线程数
     */
    private int maxIdle = 8;
    /**
     * 线程池最小闲置线程数
     */
    private int minIdle = 4;

    /**
     * 是否在创建时测试该连接是否还可用
     */
    private boolean testOnCreate = true;
    /**
     * 是否在借出线程时测试该连接是否还可用
     */
    private boolean testOnBorrow = true;
    /**
     * 是否在线程池回收线程时测试该连接是否还可用
     */
    private boolean testOnReturn = false;
    /**
     * 是否在闲置时测试该连接是否还可用
     */
    private boolean testWhileIdle = true;

    /**
     * 是否启用jmx
     */
    private boolean jmxEnabled;
    /**
     * jmx名称前缀
     */
    private String jmxNamePrefix;
    /**
     * jmx基本名称
     */
    private String jmxNameBase;

    /**
     * 节点负载均衡权重（最小为 1，用于 {@link LoadBalanceEnum#weight_round_robin} 模式，默认 1）
     */
    private int weight = 1;
}
