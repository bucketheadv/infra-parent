package io.infra.structure.logging

import org.slf4j.Logger
import org.slf4j.LoggerFactory

/**
 * 日志拼接器契约（对齐 DbeatLog 的 LogAppender，去除业务强绑定字段）。
 *
 * @author sven
 */
interface LogAppender {

    /**
     * 获取当前生效的日志构建器；脱离上下文时可能返回 null。
     */
    fun findLogBuilder(): PolyLogBuilder?

    /**
     * 追加日志文本（默认在末尾附加两个空格分隔）。
     */
    fun appendLog(log: String?): LogAppender {
        findLogBuilder()?.appendLog(log)
        return this
    }

    /**
     * 格式化追加日志文本（默认在末尾附加两个空格分隔）。
     */
    fun appendLog(format: String, arg: Any?, vararg moreArgs: Any?): LogAppender {
        val builder = findLogBuilder() ?: return this
        builder.appendLog(String.format(format, arg, *moreArgs))
        return this
    }

    /**
     * 追加日志文本（不附加尾随空格）。
     */
    fun appendLogNoBlank(log: String?): LogAppender {
        findLogBuilder()?.appendLogNoBlank(log)
        return this
    }

    /**
     * 格式化追加日志文本（不附加尾随空格）。
     */
    fun appendLogNoBlank(format: String, arg: Any?, vararg moreArgs: Any?): LogAppender {
        val builder = findLogBuilder() ?: return this
        builder.appendLogNoBlank(String.format(format, arg, *moreArgs))
        return this
    }

    /**
     * 条件追加日志文本。
     */
    fun appendLogIf(condition: Boolean, log: String?): LogAppender {
        if (condition) {
            appendLog(log)
        }
        return this
    }

    /**
     * 条件格式化追加日志文本。
     */
    fun appendLogIf(condition: Boolean, format: String, arg: Any?, vararg moreArgs: Any?): LogAppender {
        if (condition) {
            val builder = findLogBuilder() ?: return this
            builder.appendLog(String.format(format, arg, *moreArgs))
        }
        return this
    }

    /**
     * 追加结构化元数据键值对。
     */
    fun appendLogOriginData(dataKey: String?, dataContent: Any?): LogAppender {
        findLogBuilder()?.appendLogOriginData(dataKey, dataContent)
        return this
    }

    /**
     * 绑定异常信息，输出时将以 ERROR 级别打印完整异常堆栈。
     */
    fun withException(e: Throwable?): LogAppender {
        if (e != null) {
            findLogBuilder()?.withException(e)
        }
        return this
    }

    /**
     * 按指定日志级别追加日志消息（兼容旧 PolyLog 调用方式）。
     */
    fun log(message: String, level: LogLevel = LogLevel.INFO): LogAppender {
        findLogBuilder()?.log(message, level)
        return this
    }

    /**
     * 按指定日志级别格式化追加日志消息（兼容旧 PolyLog 调用方式）。
     */
    fun log(format: String, vararg args: Any?, level: LogLevel = LogLevel.INFO): LogAppender {
        val builder = findLogBuilder() ?: return this
        builder.log(String.format(format, *args), level)
        return this
    }
}

/**
 * 通用日志构建器（对齐 DbeatLogBuilder 的收集与输出机制，不含具体业务实体依赖）。
 *
 * @author sven
 */
class PolyLogBuilder : LogAppender {

    /**
     * 日志流创建时间戳（毫秒）
     */
    val time: Long = System.currentTimeMillis()

    private val logContentSb = StringBuilder()
    private val logOriginDataMap = LinkedHashMap<String, String>()
    private var exception: Throwable? = null
    private var logLevel: LogLevel = LogLevel.INFO

    override fun findLogBuilder(): PolyLogBuilder = this

    /**
     * 追加切面结构标记（如日志流名称、嵌套括号），不附加调用方文件行号。
     */
    internal fun appendRaw(text: String?): PolyLogBuilder {
        if (!text.isNullOrBlank()) {
            logContentSb.append(text).append("  ")
        }
        return this
    }

    override fun appendLog(log: String?): PolyLogBuilder {
        if (!log.isNullOrBlank()) {
            val caller = captureCaller()
            logContentSb.append("($caller) ").append(log).append("  ")
        }
        return this
    }

    override fun appendLog(format: String, arg: Any?, vararg moreArgs: Any?): PolyLogBuilder {
        return appendLog(String.format(format, arg, *moreArgs))
    }

    override fun appendLogNoBlank(log: String?): PolyLogBuilder {
        if (!log.isNullOrBlank()) {
            logContentSb.append(log)
        }
        return this
    }

    override fun appendLogNoBlank(format: String, arg: Any?, vararg moreArgs: Any?): PolyLogBuilder {
        return appendLogNoBlank(String.format(format, arg, *moreArgs))
    }

    override fun appendLogIf(condition: Boolean, log: String?): PolyLogBuilder {
        if (condition) {
            appendLog(log)
        }
        return this
    }

    override fun appendLogIf(condition: Boolean, format: String, arg: Any?, vararg moreArgs: Any?): PolyLogBuilder {
        if (condition) {
            appendLog(format, arg, *moreArgs)
        }
        return this
    }

    override fun appendLogOriginData(dataKey: String?, dataContent: Any?): PolyLogBuilder {
        if (!dataKey.isNullOrBlank()) {
            logOriginDataMap[dataKey] = dataContent?.toString()?.trim().orEmpty()
        }
        return this
    }

    override fun withException(e: Throwable?): PolyLogBuilder {
        if (e != null) {
            exception = e
            logLevel = LogLevel.ERROR
        }
        return this
    }

    /**
     * 判断是否已记录同一异常实例，避免 REQUIRED 嵌套传播时重复追加相同异常描述。
     */
    internal fun hasRecordedException(e: Throwable): Boolean = exception === e

    override fun log(message: String, level: LogLevel): PolyLogBuilder {
        appendLog(message)
        if (level.ordinal > logLevel.ordinal) {
            logLevel = level
        }
        return this
    }

    override fun log(format: String, vararg args: Any?, level: LogLevel): PolyLogBuilder {
        return log(String.format(format, *args), level)
    }

    /**
     * 判断是否尚未收集任何日志内容、元数据或异常。
     */
    fun isEmpty(): Boolean = logContentSb.isEmpty() && logOriginDataMap.isEmpty() && exception == null

    /**
     * 输出当前收集的聚合日志；若记录了异常则以 ERROR 级别附带完整堆栈输出。
     */
    fun printLog(level: LogLevel? = null) {
        val message = buildMessage()
        val capturedException = exception
        if (capturedException != null) {
            logger.error(message, capturedException)
            return
        }

        when (level ?: logLevel) {
            LogLevel.TRACE -> logger.trace(message)
            LogLevel.DEBUG -> logger.debug(message)
            LogLevel.INFO -> logger.info(message)
            LogLevel.WARN -> logger.warn(message)
            LogLevel.ERROR -> logger.error(message)
        }
    }

    /**
     * 构建最终日志文本（正文 + 可选结构化元数据）。
     */
    fun buildMessage(): String {
        val content = logContentSb.toString().trimEnd()
        if (logOriginDataMap.isEmpty()) {
            return content
        }
        val originDataText = logOriginDataMap.entries.joinToString(
            prefix = "originData={",
            postfix = "}",
            separator = ", "
        ) { "${it.key}=${it.value}" }
        return if (content.isEmpty()) originDataText else "$content  $originDataText"
    }

    /**
     * 使用 StackWalker 惰性捕获首个业务调用栈帧的文件名与行号（避免 Thread.getStackTrace 全量克隆）。
     */
    private fun captureCaller(): String {
        return stackWalker.walk { frames ->
            frames
                .filter { frame -> !shouldSkipFrame(frame.className) }
                .findFirst()
                .map { frame ->
                    val fileName = frame.fileName
                    val line = frame.lineNumber
                    if (fileName != null && line > 0) {
                        "$fileName:$line"
                    } else {
                        frame.className.substringAfterLast('.')
                    }
                }
                .orElse("unknown")
        }
    }

    companion object {
        private val logger: Logger = LoggerFactory.getLogger(LogContext::class.java)
        private val stackWalker: StackWalker = StackWalker.getInstance()

        private fun shouldSkipFrame(className: String): Boolean {
            return className == LogContext::class.java.name ||
                className == PolyLogBuilder::class.java.name ||
                className == LogAppender::class.java.name ||
                className.startsWith("io.infra.structure.logging.LogAppender$") ||
                className.startsWith("io.infra.structure.logging.aspect.") ||
                className.startsWith("java.") ||
                className.startsWith("jdk.") ||
                className.startsWith("kotlin.") ||
                className.startsWith("sun.") ||
                className.startsWith("org.springframework") ||
                className.startsWith("org.aspectj") ||
                className.contains('$')
        }
    }
}

/**
 * 切点日志构建器包装对象（对齐 DbeatLog 的 LogBuilderWrapper）。
 *
 * @property builder 本次切点使用的日志构建器
 * @property polyLog 切点上的注解实例
 * @property newCreate 是否由当前切点新建并入栈（仅新建者负责出栈打印）
 * @property nestedBracketOpened 复用外层构建器时是否打开了嵌套括号 `[`
 */
data class PolyLogBuilderWrapper(
    val builder: PolyLogBuilder,
    val polyLog: PolyLog,
    val newCreate: Boolean = false,
    val nestedBracketOpened: Boolean = false
)

/**
 * 日志级别枚举
 */
enum class LogLevel {
    TRACE,
    DEBUG,
    INFO,
    WARN,
    ERROR
}
