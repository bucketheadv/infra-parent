package io.infra.structure.logging

/**
 * PolyLog 注解，用于配置日志流名称、传播策略与返回值日志开关。
 *
 * 可标注在类或方法上，由 AOP 自动管理日志上下文生命周期；
 * 方法体内通过 `LogContext.instance().appendLog(...)` 或 `log(...)` 收集的日志，
 * 会按传播策略归入同一条日志流并在最外层（或独立日志流）结束时统一输出。
 *
 * @author sven
 * @property value 日志名称（对应 DbeatLog.logName），可为空
 * @property propagation 日志流传播策略：
 *   - [PolyLogPropagation.REQUIRED]：已有日志上下文时复用，否则新建（默认）
 *   - [PolyLogPropagation.REQUIRES_NEW]：始终新建独立日志流，结束时立即输出并恢复外层上下文
 * @property logResult 当方法返回 `BooleanPair` 时，是否自动将返回值追加到日志（默认开启）
 */
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
annotation class PolyLog(
    val value: String = "",
    val propagation: PolyLogPropagation = PolyLogPropagation.REQUIRED,
    val logResult: Boolean = true
)

/**
 * PolyLog 日志流的传播策略。
 */
enum class PolyLogPropagation {
    /** 外层已有日志上下文时复用同一日志流，否则新建（默认）。 */
    REQUIRED,

    /** 始终新建独立日志流，结束时立即输出并恢复外层日志流。 */
    REQUIRES_NEW
}
