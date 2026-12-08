package io.infra.structure.schedule.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.util.UUID

@ConfigurationProperties("infra.schedule")
class InfraScheduleProperties {
    /** 调度中心开关，默认关闭，避免引入 starter 后产生非预期任务。 */
    var enabled: Boolean = false
    /** 两次数据库扫描之间的等待时间（毫秒）。 */
    var scanIntervalMillis: Long = 1_000
    /** 节点领取任务后持有租约的时长（毫秒）。 */
    var claimLeaseMillis: Long = 60_000
    /** 单次扫描最多领取的到期任务数量。 */
    var dispatchBatchSize: Int = 100
    /** 单轮扫描最多领取的页数，避免到期任务过多时长期占用调度线程。 */
    var dispatchMaxPages: Int = 10
    /** 用于编排任务执行的基础并发工作线程数配置。 */
    var workerThreads: Int = 8
    /** 与 [workerThreads] 取较大值作为无队列有界虚拟线程池的最大并发上限，满载时立即拒绝并退回 Outbox。 */
    var workerQueueCapacity: Int = 1_000
    /** 当前调度节点标识前缀；集群部署时应配置为稳定且互不重复的值，实际租约 owner 会追加进程随机 token。 */
    var schedulerId: String = "schedule-${UUID.randomUUID()}"
    /**
     * 运行中日志超过该时长（按 trigger_time）后进入回收候选。
     * 实际是否回收还需向目标节点按 logId 探活；进程仍在则跳过。
     */
    var staleRunningLogMillis: Long = 600_000
    /** 单轮最多回收的僵尸运行中日志条数。 */
    var staleRunningLogBatchSize: Int = 100
    /** 任务未显式配置超时时的系统级最大执行时间（毫秒），0 表示不额外限制。 */
    var maxExecutionMillis: Long = 3_600_000
    /** COVER_EARLY 等待旧执行线程确认退出的最长时间（毫秒）。 */
    var coverEarlyWaitMillis: Long = 5_000
    /** 执行器 JobThread 连续空闲超过该时长后自动退出释放线程（毫秒），0 表示常驻不回收。 */
    var idleJobThreadTimeoutMillis: Long = 300_000
    /** 单条 Outbox 最大投递尝试次数，超过后终止重试并写入失败日志；0 表示不按次数限制。 */
    var outboxMaxAttempts: Int = 10
    /** 单条 Outbox 从创建起最长允许重试存活时长（毫秒），超时后终止重试；0 表示不按时长限制。 */
    var outboxMaxAgeMillis: Long = 3_600_000
    /** 执行器探活持续不可达时，活跃日志允许兜底回收的最长等待时长（毫秒），0 表示不兜底回收。 */
    var unreachableLogReapMillis: Long = 3_600_000
    /** 已结束执行日志保留时间（毫秒），0 表示不自动清理。 */
    var executionLogRetentionMillis: Long = 2_592_000_000L
    /** 单轮历史日志清理条数。 */
    var executionLogCleanupBatchSize: Int = 1_000
    /** 已投递或已取消 Outbox 记录保留时间（毫秒），0 表示不自动清理。 */
    var triggerOutboxRetentionMillis: Long = 2_592_000_000L
    /** 单轮已完成 Outbox 清理条数。 */
    var triggerOutboxCleanupBatchSize: Int = 1_000
    /** 调度扫描、僵尸回收与清理使用的定时线程数。 */
    var schedulerThreads: Int = 4
    /** 本地执行器注册和健康检查配置。 */
    var executor: ExecutorProperties = ExecutorProperties()
    /** 管理 REST 接口暴露配置。 */
    var management: ManagementProperties = ManagementProperties()

    /** 本地执行器配置。 */
    class ExecutorProperties {
        /** 是否创建并注册当前应用内执行器。 */
        var enabled: Boolean = true
        /** 执行器展示名称；未配置时回退为 [group]。 */
        var name: String? = null
        /** 执行器分组标识，全局唯一，对应 xxl-job appname。 */
        var group: String = "default"
        /** 可选的执行器对外地址。 */
        var address: String? = null
        /** 调度中心管理地址；配置后本地执行器会定时向该地址上报心跳。 */
        var adminAddress: String? = null
        /** 调度中心与执行器通信使用的共享令牌，不可在配置文件中写入明文。 */
        var accessToken: String? = null
        /** 是否校验调度中心到执行器的共享令牌；本地页面联调可暂时关闭。 */
        var authEnabled: Boolean = false
        /** 调度中心调用执行器时的连接超时（毫秒）。 */
        var connectTimeoutMillis: Long = 3_000
        /** 调度中心调用执行器时的响应超时（毫秒）。 */
        var readTimeoutMillis: Long = 30_000
        /** 向调度中心上报心跳的时间间隔（毫秒）。 */
        var heartbeatIntervalMillis: Long = 10_000
        /** 超过该时间未上报的执行器会被视为离线。 */
        var heartbeatTimeoutMillis: Long = 30_000
        /** 执行器在调度中心暂不可用时，内存中最多缓冲的业务日志行数。 */
        var handleLogMaxBufferedLines: Int = 20_000
        /** 执行器定时刷出业务日志及终态保底重试的间隔（毫秒）。 */
        var handleLogFlushMillis: Long = 500
    }

    /** 管理端接口安全开关。 */
    class ManagementProperties {
        /** 管理端点默认不暴露，接入方应在其安全网关或 Spring Security 后显式开启。 */
        var enabled: Boolean = false
        /** 管理任务配置接口的共享令牌，不可在配置文件中写入明文。 */
        var accessToken: String? = null
        /** 是否校验管理端访问令牌；接入 SSO 或网关前可暂时关闭。 */
        var authEnabled: Boolean = false
    }
}
