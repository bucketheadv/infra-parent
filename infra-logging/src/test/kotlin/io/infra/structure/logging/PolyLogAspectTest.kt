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
import org.junit.jupiter.api.extension.ExtendWith
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.context.junit.jupiter.SpringExtension

/**
 * PolyLog AOP 集成测试：验证传播策略、BooleanPair 返回值开关、异常堆栈与类级注解。
 */
@ExtendWith(SpringExtension::class)
@ContextConfiguration(classes = [PolyLogTestConfiguration::class])
class PolyLogAspectTest {

    @Autowired
    private lateinit var component: PolyLogTestComponent

    @Autowired
    private lateinit var classLevelComponent: ClassLevelPolyLogComponent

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
    fun `最外层 PolyLog 方法输出一条聚合日志并清理上下文`() {
        component.outer()

        assertThat(LogContext.isActive()).isFalse()
        assertThat(appender.list).hasSize(1)
        assertThat(appender.list[0].formattedMessage).matches(
            "outer  \\(PolyLogTestComponent\\.kt:\\d+\\) 外层开始  \\(PolyLogTestComponent\\.kt:\\d+\\) 外层信息"
        )
    }

    @Test
    fun `REQUIRED 嵌套方法复用外层日志流并包裹内层日志`() {
        component.outerCallsInner(component)

        assertThat(LogContext.isActive()).isFalse()
        assertThat(appender.list).hasSize(1)
        assertThat(appender.list[0].formattedMessage).matches(
            "outer  \\(PolyLogTestComponent\\.kt:\\d+\\) 外层-前  " +
                "inner  \\[\\(PolyLogTestComponent\\.kt:\\d+\\) 内层日志  ]  " +
                "\\(PolyLogTestComponent\\.kt:\\d+\\) 外层-后"
        )
    }

    @Test
    fun `REQUIRES_NEW 新开独立日志流并恢复外层`() {
        component.outerCallsInnerNew(component)

        assertThat(LogContext.isActive()).isFalse()
        assertThat(appender.list).hasSize(2)
        assertThat(appender.list[0].formattedMessage)
            .matches("inner-new  \\(PolyLogTestComponent\\.kt:\\d+\\) 新开日志流")
        assertThat(appender.list[1].formattedMessage).matches(
            "outer  \\(PolyLogTestComponent\\.kt:\\d+\\) 外层-前  \\(PolyLogTestComponent\\.kt:\\d+\\) 外层-后"
        )
    }

    @Test
    fun `REQUIRES_NEW 在无外层上下文时独立工作`() {
        component.innerNew()

        assertThat(LogContext.isActive()).isFalse()
        assertThat(appender.list).hasSize(1)
        assertThat(appender.list[0].formattedMessage)
            .matches("inner-new  \\(PolyLogTestComponent\\.kt:\\d+\\) 新开日志流")
    }

    @Test
    fun `返回 BooleanPair 时受 logResult 开关控制`() {
        val okResult = component.returnsBooleanPairEnabled()
        assertThat(okResult.isSuccess).isTrue()

        val failResult = component.returnsBooleanPairDisabled()
        assertThat(failResult.isSuccess).isFalse()

        assertThat(LogContext.isActive()).isFalse()
        assertThat(appender.list).hasSize(2)
        assertThat(appender.list[0].formattedMessage).matches(
            "create-order  \\(PolyLogTestComponent\\.kt:\\d+\\) 执行下单  结果\\(success=true, msg=下单成功, data=10086\\)"
        )
        assertThat(appender.list[1].formattedMessage)
            .matches("create-order  \\(PolyLogTestComponent\\.kt:\\d+\\) 执行下单")
    }

    @Test
    fun `空名称与类级别 PolyLog 注解均正常生效`() {
        component.emptyNameAnnotation()
        classLevelComponent.execute()

        assertThat(LogContext.isActive()).isFalse()
        assertThat(appender.list).hasSize(2)
        assertThat(appender.list[0].formattedMessage)
            .matches("\\(PolyLogTestComponent\\.kt:\\d+\\) 无名切面  结果\\(success=false, msg=校验失败\\)")
        assertThat(appender.list[1].formattedMessage).matches(
            "class-level  \\(PolyLogTestComponent\\.kt:\\d+\\) 类级别执行  结果\\(success=true, msg=完成, data=ok\\)"
        )
    }

    @Test
    fun `异常时追加异常信息并以 ERROR 级别附带完整堆栈输出`() {
        assertThatThrownBy { component.outerThrows() }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessage("模拟异常")

        assertThat(LogContext.isActive()).isFalse()
        assertThat(appender.list).hasSize(1)
        assertThat(appender.list[0].level).isEqualTo(Level.ERROR)
        assertThat(appender.list[0].formattedMessage)
            .matches("outer  \\(PolyLogTestComponent\\.kt:\\d+\\) 异常前的日志  异常\\(模拟异常\\)")
        assertThat(appender.list[0].throwableProxy).isNotNull()
        assertThat(appender.list[0].throwableProxy.className).isEqualTo(IllegalStateException::class.java.name)
    }

    @Test
    fun `REQUIRED 嵌套抛出同一异常时不会重复追加异常信息`() {
        assertThatThrownBy { component.outerCallsInnerThrows(component) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessage("内层异常")

        assertThat(LogContext.isActive()).isFalse()
        assertThat(appender.list).hasSize(1)
        assertThat(appender.list[0].level).isEqualTo(Level.ERROR)
        assertThat(appender.list[0].formattedMessage)
            .isEqualTo("outer-throw  inner-throw  [异常(内层异常)  ]")
        assertThat(appender.list[0].throwableProxy).isNotNull()
    }
}
