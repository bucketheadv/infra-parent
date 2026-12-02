package io.infra.structure.redis.replication.routing;

import io.infra.structure.redis.replication.commands.JedisCallback;
import io.infra.structure.redis.replication.topology.RedisEndpoint;
import io.infra.structure.redis.replication.topology.RedisTemplateTopology;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;
import redis.clients.jedis.Connection;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.exceptions.JedisException;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Redis 主从路由执行器，负责候选节点路由、单节点容错隔离与跨轮次故障转移重连。
 *
 * @author codex
 */
@Slf4j
public class RedisReplicationExecutor {
    /**
     * 所属 template 名称
     */
    private final String templateName;

    /**
     * 运行时拓扑配置
     */
    private final RedisTemplateTopology topology;

    /**
     * 候选节点选择器
     */
    private final RedisEndpointSelector endpointSelector;

    public RedisReplicationExecutor(String templateName,
                                    RedisTemplateTopology topology,
                                    RedisEndpointSelector endpointSelector) {
        this.templateName = Objects.requireNonNull(templateName, "templateName must not be null");
        this.topology = Objects.requireNonNull(topology, "topology must not be null");
        this.endpointSelector = Objects.requireNonNull(endpointSelector, "endpointSelector must not be null");
    }

    /**
     * 按路由视图模式执行 Jedis 命令回调。
     *
     * @param routeMode     当前路由模式，{@link RedisRouteMode}
     * @param callback      Jedis 执行回调
     * @param readOperation 是否为只读操作
     * @param <T>           返回值类型
     * @return 命令执行结果
     */
    public <T> T execute(RedisRouteMode routeMode, JedisCallback<T> callback, boolean readOperation) {
        List<RedisEndpoint> candidates = resolveCandidates(routeMode, readOperation);
        return executeWithCandidates(callback, candidates, readOperation);
    }

    /**
     * 使用外部指定的候选节点顺序执行 Jedis 命令回调。
     *
     * @param callback      Jedis 执行回调
     * @param candidates    候选节点列表
     * @param readOperation 是否为只读操作
     * @param <T>           返回值类型
     * @return 命令执行结果
     */
    public <T> T executeWithCandidates(JedisCallback<T> callback, List<RedisEndpoint> candidates, boolean readOperation) {
        if (CollectionUtils.isEmpty(candidates)) {
            throw new IllegalStateException("No redis endpoints configured for template " + templateName);
        }
        JedisException lastException = null;
        for (int attempt = 1; attempt <= topology.getMaxAttempts(); attempt++) {
            AttemptOutcome<T> outcome = executeSingleAttempt(callback, candidates, readOperation, attempt);
            if (outcome.succeeded()) {
                return outcome.result();
            }
            lastException = outcome.exception();
            waitBeforeNextAttempt(attempt);
        }
        throw lastException == null
                ? new JedisException("No available redis endpoint for template " + templateName)
                : lastException;
    }

    private List<RedisEndpoint> resolveCandidates(RedisRouteMode routeMode, boolean readOperation) {
        if (routeMode == RedisRouteMode.MASTER_ONLY || !readOperation) {
            return endpointSelector.selectMasterCandidates();
        }
        if (routeMode == RedisRouteMode.REPLICA_ONLY) {
            return endpointSelector.selectReplicaCandidates();
        }
        return endpointSelector.selectCandidates(true);
    }

    private <T> AttemptOutcome<T> executeSingleAttempt(JedisCallback<T> callback,
                                                       List<RedisEndpoint> candidates,
                                                       boolean readOperation,
                                                       int attempt) {
        long now = System.currentTimeMillis();
        boolean anyHealthy = hasAnyAvailableEndpoint(candidates, now);
        JedisException lastException = null;
        for (RedisEndpoint endpoint : candidates) {
            if (anyHealthy && !endpoint.isAvailable(now)) {
                continue;
            }
            AttemptOutcome<T> endpointOutcome = tryExecuteOnEndpoint(endpoint, callback, readOperation, attempt);
            if (endpointOutcome.succeeded()) {
                return endpointOutcome;
            }
            lastException = endpointOutcome.exception();
        }
        return AttemptOutcome.failure(lastException);
    }

    private boolean hasAnyAvailableEndpoint(List<RedisEndpoint> candidates, long now) {
        for (RedisEndpoint endpoint : candidates) {
            if (endpoint.isAvailable(now)) {
                return true;
            }
        }
        return false;
    }

    private <T> AttemptOutcome<T> tryExecuteOnEndpoint(RedisEndpoint endpoint,
                                                         JedisCallback<T> callback,
                                                         boolean readOperation,
                                                         int attempt) {
        boolean wasIsolated = endpoint.isIsolated();
        endpoint.incrementActive();
        try (Connection connection = endpoint.getPool().getResource();
             Jedis jedis = new Jedis(connection)) {
            T result = invokeWithReset(endpoint, jedis, callback, wasIsolated);
            return AttemptOutcome.success(result);
        } catch (JedisException e) {
            endpoint.markFailure(topology.getFailoverCooldownMillis());
            log.warn("redis节点访问失败并短暂下线, template: {}, endpoint: {}, readOperation: {}, attempt: {}, cooldownMs: {}, cause: {}",
                    templateName, endpoint.getAddress(), readOperation, attempt,
                    topology.getFailoverCooldownMillis(), ExceptionUtils.getRootCauseMessage(e));
            return AttemptOutcome.failure(e);
        } finally {
            endpoint.decrementActive();
        }
    }

    private <T> T invokeWithReset(RedisEndpoint endpoint,
                                    Jedis jedis,
                                    JedisCallback<T> callback,
                                    boolean wasIsolated) {
        try {
            if (topology.isProbeOnRecover() && wasIsolated) {
                verifyRecoverProbe(jedis);
            }
            T result = callback.apply(jedis);
            endpoint.markSuccess();
            if (wasIsolated) {
                log.info("redis节点已重连恢复上线, template: {}, endpoint: {}", templateName, endpoint.getAddress());
            }
            return result;
        } finally {
            jedis.resetState();
        }
    }

    private void verifyRecoverProbe(Jedis jedis) {
        String pong = jedis.ping();
        if (!"PONG".equalsIgnoreCase(pong)) {
            throw new JedisException("Redis recover probe failed, response: " + pong);
        }
    }

    private void waitBeforeNextAttempt(int attempt) {
        if (attempt >= topology.getMaxAttempts() || topology.getRetryIntervalMillis() <= 0) {
            return;
        }
        try {
            TimeUnit.MILLISECONDS.sleep(topology.getRetryIntervalMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new JedisException("redis retry interrupted", e);
        }
    }

    /**
     * 单次尝试执行结果载体。
     *
     * @param succeeded 是否执行成功
     * @param result    成功返回值
     * @param exception 失败异常
     * @param <T>       返回值类型
     */
    private record AttemptOutcome<T>(boolean succeeded, T result, JedisException exception) {
        private static <T> AttemptOutcome<T> success(T result) {
            return new AttemptOutcome<>(true, result, null);
        }

        private static <T> AttemptOutcome<T> failure(JedisException exception) {
            return new AttemptOutcome<>(false, null, exception);
        }
    }
}
