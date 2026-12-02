package io.infra.structure.redis.constants;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.apache.commons.lang3.StringUtils;

/**
 * Redis 从节点读负载均衡策略枚举。
 *
 * @author qinglin.liu
 * created at 2024/3/15 10:06
 */
@Getter
@AllArgsConstructor
public enum LoadBalanceEnum {
    /**
     * 随机算法
     */
    random("random", "随机算法"),
    /**
     * 轮询算法
     */
    round_robin("round_robin", "轮询算法"),
    /**
     * 加权轮询算法
     */
    weight_round_robin("weight_round_robin", "加权轮询算法"),
    /**
     * 最少活跃请求数算法
     */
    least_active("least_active", "最少活跃数算法"),
    /**
     * 顺序故障转移算法
     */
    failover("failover", "顺序故障转移算法"),
    ;

    private final String code;

    private final String desc;

    /**
     * 根据策略编码安全解析枚举，未匹配时返回 null。
     *
     * @param code 策略编码
     * @return 匹配的枚举，未命中时返回 null
     */
    public static LoadBalanceEnum of(String code) {
        if (StringUtils.isBlank(code)) {
            return null;
        }
        String normalized = code.trim();
        for (LoadBalanceEnum item : values()) {
            if (item.code.equalsIgnoreCase(normalized)) {
                return item;
            }
        }
        return null;
    }
}
