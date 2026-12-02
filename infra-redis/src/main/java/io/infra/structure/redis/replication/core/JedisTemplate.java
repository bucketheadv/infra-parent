package io.infra.structure.redis.replication.core;

import io.infra.structure.redis.replication.commands.JedisCallback;
import io.infra.structure.redis.replication.commands.JedisMultiCallback;
import io.infra.structure.redis.replication.commands.JedisPipelineCallback;
import redis.clients.jedis.BinaryJedisPubSub;
import redis.clients.jedis.JedisPubSub;
import redis.clients.jedis.commands.ClusterCommands;
import redis.clients.jedis.commands.ControlBinaryCommands;
import redis.clients.jedis.commands.ControlCommands;
import redis.clients.jedis.commands.DatabaseCommands;
import redis.clients.jedis.commands.GenericControlCommands;
import redis.clients.jedis.commands.JedisBinaryCommands;
import redis.clients.jedis.commands.JedisCommands;
import redis.clients.jedis.commands.ModuleCommands;
import redis.clients.jedis.commands.SentinelCommands;
import redis.clients.jedis.commands.ServerCommands;

import java.io.Closeable;
import java.util.List;

/**
 * @author qinglinl
 * Created on 2022/2/11 10:00 上午
 */
public interface JedisTemplate extends ServerCommands, DatabaseCommands, JedisCommands, JedisBinaryCommands, ControlCommands, ControlBinaryCommands, ClusterCommands, ModuleCommands, GenericControlCommands, SentinelCommands, Closeable {
    /**
     * 返回强制路由到主节点的模板视图（适用于写后立即读等需要强一致读主节点的场景）
     */
    JedisTemplate master();

    /**
     * 返回优先路由到从节点的模板视图
     */
    JedisTemplate replica();

    /**
     * 返回优先路由到从节点的模板视图（replica 别名）
     */
    default JedisTemplate slave() {
        return replica();
    }

    /**
     * 在主节点上执行回调
     */
    <T> T executeOnMaster(JedisCallback<T> callback);

    /**
     * 在从节点上执行只读回调（无可用从节点时按拓扑策略回退主节点）
     */
    <T> T executeOnSlave(JedisCallback<T> callback);

    /**
     * multi操作
     * @param callback 回调方法
     * @return java.util.List<Object>
     */
    List<Object> multi(JedisMultiCallback callback);

    /**
     * 管道操作
     * @param callback 回调方法
     * @return java.util.List<Object>
     */
    List<Object> doInMasterPipeline(JedisPipelineCallback callback);

    /**
     * 管道操作
     * @param callback 回调方法
     * @return java.util.List<Object>
     */
    List<Object> doInSlavePipeline(JedisPipelineCallback callback);

    /**
     * 发布消息
     * @param channel 发布主题
     * @param message 发布消息内容
     * @return
     */
    long publish(final byte[] channel, final byte[] message);

    /**
     * 发布消息
     * @param channel 发布主题
     * @param message 发布消息内容
     * @return
     */
    long publish(final String channel, final String message);

    /**
     * 订阅消息
     * @param jedisPubSub 回调方法
     * @param channels 订阅消息主题
     */
    void subscribe(final JedisPubSub jedisPubSub, final String... channels);

    /**
     * 订阅消息
     * @param jedisPubSub 回调方法
     * @param channels 订阅消息主题
     */
    void subscribe(BinaryJedisPubSub jedisPubSub, final byte[]... channels);

    /**
     * 订阅消息
     * @param jedisPubSub 回调方法
     * @param patterns 消息主题模式匹配
     */
    void psubscribe(final JedisPubSub jedisPubSub, final String... patterns);

    /**
     * 订阅消息
     * @param jedisPubSub 回调方法
     * @param patterns 消息主题模式匹配
     */
    void psubscribe(BinaryJedisPubSub jedisPubSub, final byte[]... patterns);
}
