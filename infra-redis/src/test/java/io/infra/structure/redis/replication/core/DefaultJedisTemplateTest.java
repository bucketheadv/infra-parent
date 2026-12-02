package io.infra.structure.redis.replication.core;

import io.infra.structure.redis.constants.LoadBalanceEnum;
import io.infra.structure.redis.properties.RedisTemplateConfig;
import io.infra.structure.redis.replication.topology.RedisEndpoint;
import io.infra.structure.redis.replication.topology.RedisNodeGroup;
import io.infra.structure.redis.replication.topology.RedisTemplateTopology;
import org.junit.jupiter.api.Test;
import redis.clients.jedis.CommandObject;
import redis.clients.jedis.Connection;
import redis.clients.jedis.ConnectionPool;
import redis.clients.jedis.exceptions.JedisConnectionException;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DefaultJedisTemplateTest {

    private RedisEndpoint mockEndpoint(String address, boolean master, int weight, String tag) {
        ConnectionPool pool = mock(ConnectionPool.class);
        Connection connection = mock(Connection.class);
        when(pool.getResource()).thenReturn(connection);
        when(connection.isConnected()).thenReturn(false);
        when(connection.getStatusCodeReply()).thenReturn("PONG");
        when(connection.executeCommand(any(CommandObject.class))).thenReturn(tag);
        return new RedisEndpoint("default", address, master, pool, weight);
    }

    @Test
    void shouldRouteWriteToMasterAndReadToSlavesAndSupportMasterReadView() {
        RedisEndpoint master = mockEndpoint("127.0.0.1:6379", true, 1, "MASTER");
        RedisEndpoint slave1 = mockEndpoint("127.0.0.1:6380", false, 1, "SLAVE-1");
        RedisEndpoint slave2 = mockEndpoint("127.0.0.1:6381", false, 1, "SLAVE-2");

        RedisTemplateTopology topology = new RedisTemplateTopology(
                LoadBalanceEnum.round_robin,
                RedisTemplateConfig.ReadPreference.replica_preferred,
                2,
                0L,
                0L,
                true,
                List.of(new RedisNodeGroup("default", master, List.of(slave1, slave2)))
        );

        try (DefaultJedisTemplate template = new DefaultJedisTemplate("main", topology)) {
            // 写操作固定走主节点
            assertEquals("MASTER", template.set("k", "v"));

            // 读操作默认走从节点（round_robin 依次命中 slave1、slave2）
            assertEquals("SLAVE-1", template.get("k"));
            assertEquals("SLAVE-2", template.get("k"));
            assertEquals("SLAVE-1", template.get("k"));

            // 强制读主节点视图与回调均走主节点
            assertEquals("MASTER", template.master().get("k"));
            assertEquals("MASTER", template.executeOnMaster(jedis -> jedis.get("k")));
        }
    }

    @Test
    void shouldSupportWeightRoundRobinLeastActiveAndFailoverLoadBalance() {
        RedisEndpoint master = mockEndpoint("127.0.0.1:6379", true, 1, "MASTER");
        RedisEndpoint slave1 = mockEndpoint("127.0.0.1:6380", false, 2, "SLAVE-1");
        RedisEndpoint slave2 = mockEndpoint("127.0.0.1:6381", false, 1, "SLAVE-2");

        // 1. 加权轮询 weight_round_robin (2:1)
        RedisTemplateTopology weightedTopology = new RedisTemplateTopology(
                LoadBalanceEnum.weight_round_robin,
                RedisTemplateConfig.ReadPreference.replica_preferred,
                2,
                0L,
                0L,
                false,
                List.of(new RedisNodeGroup("default", master, List.of(slave1, slave2)))
        );
        try (DefaultJedisTemplate weightedTemplate = new DefaultJedisTemplate("weighted", weightedTopology)) {
            assertEquals("SLAVE-1", weightedTemplate.get("k"));
            assertEquals("SLAVE-1", weightedTemplate.get("k"));
            assertEquals("SLAVE-2", weightedTemplate.get("k"));
        }

        // 2. 最少活跃数 least_active
        RedisTemplateTopology leastActiveTopology = new RedisTemplateTopology(
                LoadBalanceEnum.least_active,
                RedisTemplateConfig.ReadPreference.replica_preferred,
                2,
                0L,
                0L,
                false,
                List.of(new RedisNodeGroup("default", master, List.of(slave1, slave2)))
        );
        try (DefaultJedisTemplate leastActiveTemplate = new DefaultJedisTemplate("least", leastActiveTopology)) {
            slave1.incrementActive();
            try {
                assertEquals("SLAVE-2", leastActiveTemplate.get("k"));
            } finally {
                slave1.decrementActive();
            }
        }

        // 3. 顺序故障转移 failover（固定优先第一个可用从节点）
        RedisTemplateTopology failoverTopology = new RedisTemplateTopology(
                LoadBalanceEnum.failover,
                RedisTemplateConfig.ReadPreference.replica_preferred,
                2,
                0L,
                0L,
                false,
                List.of(new RedisNodeGroup("default", master, List.of(slave1, slave2)))
        );
        try (DefaultJedisTemplate failoverTemplate = new DefaultJedisTemplate("failover", failoverTopology)) {
            assertEquals("SLAVE-1", failoverTemplate.get("k"));
            assertEquals("SLAVE-1", failoverTemplate.get("k"));
        }
    }

    @Test
    void shouldIsolateFailedSlaveTemporarilyAndAutoRecoverWhenReconnected() throws Exception {
        RedisEndpoint master = mockEndpoint("127.0.0.1:6379", true, 1, "MASTER");

        AtomicBoolean slave1Down = new AtomicBoolean(true);
        ConnectionPool slave1Pool = mock(ConnectionPool.class);
        Connection slave1Conn = mock(Connection.class);
        when(slave1Pool.getResource()).thenAnswer(inv -> {
            if (slave1Down.get()) {
                throw new JedisConnectionException("Connection refused");
            }
            return slave1Conn;
        });
        when(slave1Conn.isConnected()).thenReturn(false);
        when(slave1Conn.getStatusCodeReply()).thenReturn("PONG");
        when(slave1Conn.executeCommand(any(CommandObject.class))).thenReturn("SLAVE-1");
        RedisEndpoint slave1 = new RedisEndpoint("default", "127.0.0.1:6380", false, slave1Pool, 1);

        RedisEndpoint slave2 = mockEndpoint("127.0.0.1:6381", false, 1, "SLAVE-2");

        RedisTemplateTopology topology = new RedisTemplateTopology(
                LoadBalanceEnum.failover,
                RedisTemplateConfig.ReadPreference.replica_preferred,
                2,
                0L,
                250L,
                true,
                List.of(new RedisNodeGroup("default", master, List.of(slave1, slave2)))
        );

        try (DefaultJedisTemplate template = new DefaultJedisTemplate("recover", topology)) {
            // 首次读取：slave1 故障抛异常，短暂下线隔离，当前请求自动故障转移到 slave2
            assertEquals("SLAVE-2", template.get("k"));
            assertTrue(slave1.isIsolated());

            // 故障恢复：slave1 网络恢复，等待后台探活或隔离期满自动重连恢复
            slave1Down.set(false);
            TimeUnit.MILLISECONDS.sleep(450L);

            // slave1 已自动恢复上线，failover 模式重新优先命中 slave1
            assertFalse(slave1.isIsolated());
            assertEquals("SLAVE-1", template.get("k"));
        }
    }
}
