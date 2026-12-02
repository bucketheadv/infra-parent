package io.infra.structure.logging

import io.infra.structure.core.support.BooleanPair
import org.springframework.stereotype.Component

/**
 * PolyLog AOP 测试用组件。
 * 通过注入代理对象互相调用，确保都经过 Spring AOP 代理。
 */
@Component
class PolyLogTestComponent {

    @PolyLog("outer")
    fun outer() {
        LogContext.instance().appendLog("外层开始")
        LogContext.info("外层信息")
    }

    @PolyLog("inner")
    fun inner() {
        LogContext.instance().appendLog("内层日志")
    }

    @PolyLog(value = "inner-new", propagation = PolyLogPropagation.REQUIRES_NEW)
    fun innerNew() {
        LogContext.instance().appendLog("新开日志流")
    }

    @PolyLog("outer")
    fun outerCallsInner(inner: PolyLogTestComponent) {
        LogContext.instance().appendLog("外层-前")
        inner.inner()
        LogContext.instance().appendLog("外层-后")
    }

    @PolyLog("outer")
    fun outerCallsInnerNew(inner: PolyLogTestComponent) {
        LogContext.instance().appendLog("外层-前")
        inner.innerNew()
        LogContext.instance().appendLog("外层-后")
    }

    @PolyLog("outer")
    fun outerThrows() {
        LogContext.instance().appendLog("异常前的日志")
        throw IllegalStateException("模拟异常")
    }

    @PolyLog("inner-throw")
    fun innerThrows() {
        throw IllegalStateException("内层异常")
    }

    @PolyLog("outer-throw")
    fun outerCallsInnerThrows(inner: PolyLogTestComponent) {
        inner.innerThrows()
    }

    @PolyLog("create-order")
    fun returnsBooleanPairEnabled(): BooleanPair<Long> {
        LogContext.instance().appendLog("执行下单")
        return BooleanPair.ok("下单成功", 10086L)
    }

    @PolyLog(value = "create-order", logResult = false)
    fun returnsBooleanPairDisabled(): BooleanPair<Long> {
        LogContext.instance().appendLog("执行下单")
        return BooleanPair.fail("余额不足", 0L)
    }

    @PolyLog
    fun emptyNameAnnotation(): BooleanPair<Void> {
        LogContext.instance().appendLog("无名切面")
        return BooleanPair.fail("校验失败")
    }
}

/**
 * 类级别 @PolyLog 测试组件。
 */
@Component
@PolyLog("class-level")
class ClassLevelPolyLogComponent {

    fun execute(): BooleanPair<String> {
        LogContext.instance().appendLog("类级别执行")
        return BooleanPair.ok("完成", "ok")
    }
}
