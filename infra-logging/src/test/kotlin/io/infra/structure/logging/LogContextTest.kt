package io.infra.structure.logging

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory

/**
 * LogContext 与 PolyLogBuilder 单元测试：覆盖单栈模型、链式追加、元数据、异常与 ThreadLocal 清理。
 */
class LogContextTest {

    private val appender = ListAppender<ILoggingEvent>()
    private val logger = LoggerFactory.getLogger(LogContext::class.java) as Logger

    @BeforeEach
    fun setUp() {
        appender.start()
        logger.addAppender(appender)
        LogContext.clear()
    }

    @AfterEach
    fun tearDown() {
        logger.detachAppender(appender)
        LogContext.clear()
    }

    @Test
    fun `instance 返回单例且无上下文时追加静默忽略并不激活 ThreadLocal`() {
        assertThat(LogContext.instance()).isSameAs(LogContext.instance())
        assertThat(LogContext.isActive()).isFalse()

        LogContext.instance()
            .appendLog("未开启上下文")
            .appendLog("应跳过格式化=%d", "not-a-number")
            .appendLogNoBlank("应跳过格式化=%d", "not-a-number")
            .appendLogIf(true, "条件日志")
            .appendLogIf(true, "应跳过格式化=%d", "not-a-number")
            .appendLogOriginData("k", "v")
        LogContext.info("静态日志")
        LogContext.info("应跳过格式化=%d", "not-a-number")

        assertThat(LogContext.isActive()).isFalse()
        assertThat(appender.list).isEmpty()
    }

    @Test
    fun `withContext 支持链式追加、条件追加与结构化元数据并自动清理`() {
        LogContext.withContext("order") { builder ->
            assertThat(LogContext.isActive()).isTrue()
            builder.appendLog("创建订单")
                .appendLog("id=%d", 1001)
                .appendLogIf(true, "命中优惠")
                .appendLogIf(false, "不应出现")
                .appendLogNoBlank("[ok]")
                .appendLogOriginData("trace", "t-1")
                .appendLogOriginData("channel", "app")
        }

        assertThat(LogContext.isActive()).isFalse()
        assertThat(appender.list).hasSize(1)
        assertThat(appender.list[0].level).isEqualTo(Level.INFO)
        assertThat(appender.list[0].formattedMessage).matches(
            "order  \\(LogContextTest\\.kt:\\d+\\) 创建订单  " +
                "\\(LogContextTest\\.kt:\\d+\\) id=1001  " +
                "\\(LogContextTest\\.kt:\\d+\\) 命中优惠  " +
                "\\[ok]  originData=\\{trace=t-1, channel=app}"
        )
    }

    @Test
    fun `log 级别取最高级且 withException 打印完整异常堆栈`() {
        LogContext.withContext("warn-flow") { builder ->
            builder.log("普通消息", LogLevel.INFO)
            builder.log("告警消息", LogLevel.WARN)
        }
        assertThat(appender.list).hasSize(1)
        assertThat(appender.list[0].level).isEqualTo(Level.WARN)
        assertThat(appender.list[0].throwableProxy).isNull()

        assertThatThrownBy {
            LogContext.withContext("err-flow") {
                LogContext.instance().appendLog("处理中")
                throw IllegalArgumentException("参数非法")
            }
        }.isInstanceOf(IllegalArgumentException::class.java)

        assertThat(LogContext.isActive()).isFalse()
        assertThat(appender.list).hasSize(2)
        assertThat(appender.list[1].level).isEqualTo(Level.ERROR)
        assertThat(appender.list[1].formattedMessage)
            .matches("err-flow  \\(LogContextTest\\.kt:\\d+\\) 处理中  异常\\(参数非法\\)")
        assertThat(appender.list[1].throwableProxy).isNotNull()
        assertThat(appender.list[1].throwableProxy.className).isEqualTo(IllegalArgumentException::class.java.name)
    }

    @Test
    fun `栈式 push 与 poll 隔离嵌套独立流并在弹空后清理 ThreadLocal`() {
        val outer = PolyLogBuilder().appendRaw("outer")
        val inner = PolyLogBuilder().appendRaw("inner")

        LogContext.instance().push(outer)
        LogContext.instance().appendLog("外层前")

        LogContext.instance().push(inner)
        LogContext.instance().appendLog("内层")
        assertThat(LogContext.instance().poll()).isSameAs(inner)
        assertThat(LogContext.isActive()).isTrue()

        LogContext.instance().appendLog("外层后")
        assertThat(LogContext.instance().poll()).isSameAs(outer)
        assertThat(LogContext.isActive()).isFalse()

        assertThat(inner.buildMessage()).matches("inner  \\(LogContextTest\\.kt:\\d+\\) 内层")
        assertThat(outer.buildMessage())
            .matches("outer  \\(LogContextTest\\.kt:\\d+\\) 外层前  \\(LogContextTest\\.kt:\\d+\\) 外层后")
    }
}
