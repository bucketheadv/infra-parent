package io.infra.structure.core.support;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.apache.commons.lang3.StringUtils;

/**
 * 通用布尔结果返回对象，封装执行是否成功、描述信息及携带数据。
 *
 * @param <T> 携带的数据类型
 * @author sven
 */
@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class BooleanPair<T> {

    /**
     * 是否成功
     */
    private boolean success;

    /**
     * 结果描述信息
     */
    private String msg;

    /**
     * 携带的业务数据
     */
    private T data;

    /**
     * 构造成功结果
     */
    public static <T> BooleanPair<T> ok() {
        return ok(null, null);
    }

    /**
     * 构造带数据的成功结果
     */
    public static <T> BooleanPair<T> ok(T data) {
        return ok(null, data);
    }

    /**
     * 构造带描述与数据的成功结果
     */
    public static <T> BooleanPair<T> ok(String msg, T data) {
        return of(true, msg, data);
    }

    /**
     * 构造失败结果
     */
    public static <T> BooleanPair<T> fail() {
        return fail(null, null);
    }

    /**
     * 构造带失败原因的结果
     */
    public static <T> BooleanPair<T> fail(String msg) {
        return fail(msg, null);
    }

    /**
     * 构造带失败原因与数据的结果
     */
    public static <T> BooleanPair<T> fail(String msg, T data) {
        return of(false, msg, data);
    }

    /**
     * 构造指定状态的结果
     */
    public static <T> BooleanPair<T> of(boolean success, String msg, T data) {
        return BooleanPair.<T>builder()
                .success(success)
                .msg(msg)
                .data(data)
                .build();
    }

    /**
     * 格式化为简洁的日志描述文本
     */
    public String toLogString() {
        StringBuilder sb = new StringBuilder();
        sb.append("success=").append(success);
        if (StringUtils.isNotBlank(msg)) {
            sb.append(", msg=").append(msg);
        }
        if (data != null) {
            sb.append(", data=").append(data);
        }
        return sb.toString();
    }
}
