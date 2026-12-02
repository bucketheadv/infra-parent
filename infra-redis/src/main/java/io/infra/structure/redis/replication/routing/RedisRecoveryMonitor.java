package io.infra.structure.redis.replication.routing;

import io.infra.structure.redis.replication.topology.RedisEndpoint;
import io.infra.structure.redis.replication.topology.RedisTemplateTopology;
import lombok.extern.slf4j.Slf4j;

import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 隔离节点后台探活恢复监视器，定期检查已过隔离期的节点并尝试重连上线。
 *
 * @author codex
 */
@Slf4j
public class RedisRecoveryMonitor implements AutoCloseable {
    /**
     * 最小探活调度间隔，单位毫秒
     */
    private static final long MIN_PROBE_INTERVAL_MS = 200L;

    /**
     * 最大探活调度间隔，单位毫秒
     */
    private static final long MAX_PROBE_INTERVAL_MS = 2_000L;

    /**
     * 所属 template 名称
     */
    private final String templateName;

    /**
     * 运行时拓扑配置
     */
    private final RedisTemplateTopology topology;

    /**
     * 后台调度线程池（无需探活时为 null）
     */
    private final ScheduledExecutorService scheduler;

    public RedisRecoveryMonitor(String templateName, RedisTemplateTopology topology) {
        this.templateName = Objects.requireNonNull(templateName, "templateName must not be null");
        this.topology = Objects.requireNonNull(topology, "topology must not be null");
        this.scheduler = initSchedulerIfNeeded();
    }

    private ScheduledExecutorService initSchedulerIfNeeded() {
        if (topology.getFailoverCooldownMillis() <= 0 || !hasPoolEndpoints()) {
            return null;
        }
        long intervalMillis = Math.clamp(topology.getFailoverCooldownMillis() / 2, MIN_PROBE_INTERVAL_MS, MAX_PROBE_INTERVAL_MS);
        ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "redis-recover-" + templateName);
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(this::recoverIsolatedEndpoints, intervalMillis, intervalMillis, TimeUnit.MILLISECONDS);
        return executor;
    }

    private boolean hasPoolEndpoints() {
        for (RedisEndpoint endpoint : topology.getAllEndpoints()) {
            if (endpoint != null && endpoint.getPool() != null) {
                return true;
            }
        }
        return false;
    }

    private void recoverIsolatedEndpoints() {
        try {
            long now = System.currentTimeMillis();
            for (RedisEndpoint endpoint : topology.getAllEndpoints()) {
                tryRecoverEndpoint(endpoint, now);
            }
        } catch (Exception e) {
            log.debug("redis后台探活任务异常, template: {}", templateName, e);
        }
    }

    private void tryRecoverEndpoint(RedisEndpoint endpoint, long now) {
        if (endpoint == null || !endpoint.isIsolated() || !endpoint.isAvailable(now)) {
            return;
        }
        if (!topology.isProbeOnRecover() || endpoint.probeAndRecover()) {
            endpoint.markSuccess();
            log.info("redis节点已自动重连恢复上线, template: {}, endpoint: {}", templateName, endpoint.getAddress());
            return;
        }
        endpoint.markFailure(topology.getFailoverCooldownMillis());
    }

    @Override
    public void close() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }
}
