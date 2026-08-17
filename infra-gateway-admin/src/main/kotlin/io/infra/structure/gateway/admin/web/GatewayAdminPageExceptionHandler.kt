package io.infra.structure.gateway.admin.web

import org.slf4j.LoggerFactory
import org.springframework.web.bind.annotation.ControllerAdvice
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.servlet.ModelAndView

/** Thymeleaf 页面异常统一转友好错误页，避免向浏览器输出堆栈。 */
@ControllerAdvice(assignableTypes = [GatewayAdminPageController::class])
class GatewayAdminPageExceptionHandler {

    private val log = LoggerFactory.getLogger(GatewayAdminPageExceptionHandler::class.java)

    @ExceptionHandler(IllegalArgumentException::class)
    fun illegalArgument(exception: IllegalArgumentException): ModelAndView {
        log.warn("网关管理页面参数异常: {}", exception.message)
        return errorView(exception.message ?: "请求参数不合法")
    }

    @ExceptionHandler(Exception::class)
    fun unexpected(exception: Exception): ModelAndView {
        log.error("网关管理页面异常", exception)
        return errorView("页面加载异常：${exception.message ?: "未知错误"}")
    }

    private fun errorView(message: String): ModelAndView =
        ModelAndView("gateway-error").apply {
            addObject("errorMessage", message)
        }
}
