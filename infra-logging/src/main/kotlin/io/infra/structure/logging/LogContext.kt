package io.infra.structure.logging

import java.util.ArrayDeque
import java.util.Deque

/**
 * 日志上下文门面（对齐 DbeatLog 的 LogContext 单例栈模型）。
 *
 * 使用单个 ThreadLocal<Deque<PolyLogBuilder>> 维护当前线程的日志构建器栈：
 * - REQUIRED：栈顶已有构建器时直接复用，否则新建并入栈
 * - REQUIRES_NEW：始终新建独立构建器并压栈，退出时弹出打印，栈顶自然恢复为外层构建器
 * - 脱离 @PolyLog 切面且未手动开启上下文时，所有追加操作静默忽略，不会分配或残留 ThreadLocal
 *
 * @author sven
 */
class LogContext private constructor() : LogAppender {

    override fun findLogBuilder(): PolyLogBuilder? = peek()

    /**
     * 获取当前栈顶日志构建器（无活跃上下文时返回 null，不触发 ThreadLocal 写入）。
     */
    internal fun peek(): PolyLogBuilder? = lookupKeyHolder.get()?.peek()

    /**
     * 将新的日志构建器压入当前线程栈顶。
     */
    internal fun push(builder: PolyLogBuilder) {
        val deque = lookupKeyHolder.get() ?: ArrayDeque<PolyLogBuilder>().also { lookupKeyHolder.set(it) }
        deque.push(builder)
    }

    /**
     * 弹出当前线程栈顶日志构建器；栈空时立即清理 ThreadLocal 防止内存泄漏与线程复用串号。
     */
    internal fun poll(): PolyLogBuilder? {
        val deque = lookupKeyHolder.get() ?: return null
        val builder = deque.poll()
        if (deque.isEmpty()) {
            lookupKeyHolder.remove()
        }
        return builder
    }

    /**
     * 按注解传播策略初始化切点日志上下文。
     */
    fun handleInitLogContext(polyLog: PolyLog): PolyLogBuilderWrapper {
        return when (polyLog.propagation) {
            PolyLogPropagation.REQUIRED -> resolveRequiredBuilder(polyLog)
            PolyLogPropagation.REQUIRES_NEW -> resolveRequiresNewBuilder(polyLog)
        }
    }

    /**
     * 处理切点结束时的日志输出与出栈逻辑。
     */
    fun handleLogPrintLogic(wrapper: PolyLogBuilderWrapper?) {
        if (wrapper == null) {
            return
        }
        if (!wrapper.newCreate) {
            if (wrapper.nestedBracketOpened) {
                wrapper.builder.appendRaw("]")
            }
            return
        }
        poll()?.printLog()
    }

    private fun resolveRequiredBuilder(polyLog: PolyLog): PolyLogBuilderWrapper {
        val existing = peek()
        if (existing == null) {
            val builder = PolyLogBuilder().appendRaw(polyLog.value)
            push(builder)
            return PolyLogBuilderWrapper(builder = builder, polyLog = polyLog, newCreate = true)
        }

        val openedBracket = polyLog.value.isNotBlank()
        if (openedBracket) {
            existing.appendRaw(polyLog.value).appendLogNoBlank("[")
        }
        return PolyLogBuilderWrapper(
            builder = existing,
            polyLog = polyLog,
            newCreate = false,
            nestedBracketOpened = openedBracket
        )
    }

    private fun resolveRequiresNewBuilder(polyLog: PolyLog): PolyLogBuilderWrapper {
        val builder = PolyLogBuilder().appendRaw(polyLog.value)
        push(builder)
        return PolyLogBuilderWrapper(builder = builder, polyLog = polyLog, newCreate = true)
    }

    companion object {
        private val lookupKeyHolder = ThreadLocal<Deque<PolyLogBuilder>>()
        private val INSTANCE = LogContext()

        /**
         * 获取全局唯一 LogContext 门面实例。
         */
        @JvmStatic
        fun instance(): LogContext = INSTANCE

        /**
         * 判断当前线程是否存在活跃的日志上下文。
         */
        @JvmStatic
        fun isActive(): Boolean = !lookupKeyHolder.get().isNullOrEmpty()

        /**
         * 强制清理当前线程的全部日志上下文栈（主要用于测试或异常兜底）。
         */
        @JvmStatic
        fun clear() {
            lookupKeyHolder.remove()
        }

        /**
         * 编程式开启一条独立日志流并在代码块结束时自动输出与出栈（脱离 @PolyLog 注解时使用）。
         */
        @JvmStatic
        fun withContext(name: String = "", block: (PolyLogBuilder) -> Unit) {
            val builder = PolyLogBuilder().appendRaw(name)
            INSTANCE.push(builder)
            try {
                block(builder)
            } catch (e: Throwable) {
                builder.appendRaw(String.format("异常(%s)", e.message ?: e.javaClass.simpleName)).withException(e)
                throw e
            } finally {
                INSTANCE.poll()?.printLog()
            }
        }

        /**
         * 记录 INFO 级别日志。
         */
        @JvmStatic
        fun info(message: String) {
            INSTANCE.log(message, LogLevel.INFO)
        }

        /**
         * 记录 INFO 级别日志（带格式化参数）。
         */
        @JvmStatic
        fun info(format: String, vararg args: Any?) {
            INSTANCE.log(format, *args, level = LogLevel.INFO)
        }
    }
}
