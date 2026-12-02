package io.infra.structure.logging.aspect

import io.infra.structure.core.support.BooleanPair
import io.infra.structure.logging.LogContext
import io.infra.structure.logging.PolyLog
import org.aspectj.lang.ProceedingJoinPoint
import org.aspectj.lang.annotation.Around
import org.aspectj.lang.annotation.Aspect
import org.aspectj.lang.reflect.MethodSignature
import org.springframework.aop.support.AopUtils
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component

/**
 * PolyLog 注解的 AOP 切面（对齐 DbeatLog 的 PeanutLogAop 生命周期）。
 *
 * - 进入切点：按传播策略初始化或复用当前线程栈顶的 PolyLogBuilder
 * - 正常返回：当返回值为 [BooleanPair] 且 `logResult = true` 时自动追加结果描述
 * - 抛出异常：自动追加异常信息并绑定异常对象，最终以 ERROR 级别输出完整堆栈
 * - 退出切点：仅由新建日志流的切点负责出栈输出，嵌套 REQUIRED 切点仅闭合嵌套块
 *
 * @author sven
 */
@Aspect
@Component
@Order(1)
class PolyLogAspect {

    @Around("@annotation(io.infra.structure.logging.PolyLog) || @within(io.infra.structure.logging.PolyLog)")
    fun around(joinPoint: ProceedingJoinPoint): Any? {
        val annotation = getAnnotation(joinPoint) ?: return joinPoint.proceed()

        val wrapper = LogContext.instance().handleInitLogContext(annotation)
        return try {
            val methodResult = joinPoint.proceed()
            if (methodResult is BooleanPair<*> && annotation.logResult) {
                wrapper.builder.appendRaw(String.format("结果(%s)", methodResult.toLogString()))
            }
            methodResult
        } catch (e: Throwable) {
            if (!wrapper.builder.hasRecordedException(e)) {
                wrapper.builder
                    .appendRaw(String.format("异常(%s)", e.message ?: e.javaClass.simpleName))
                    .withException(e)
            }
            throw e
        } finally {
            LogContext.instance().handleLogPrintLogic(wrapper)
        }
    }

    /**
     * 获取 @PolyLog 注解（优先方法注解，兼容接口代理目标方法，其次类注解）。
     */
    private fun getAnnotation(joinPoint: ProceedingJoinPoint): PolyLog? {
        val signature = joinPoint.signature as? MethodSignature ?: return null
        val targetClass = joinPoint.target?.javaClass

        val specificMethod = if (targetClass != null) {
            AopUtils.getMostSpecificMethod(signature.method, targetClass)
        } else {
            signature.method
        }

        specificMethod.getAnnotation(PolyLog::class.java)?.let { return it }
        signature.method.getAnnotation(PolyLog::class.java)?.let { return it }
        return targetClass?.getAnnotation(PolyLog::class.java)
    }
}
