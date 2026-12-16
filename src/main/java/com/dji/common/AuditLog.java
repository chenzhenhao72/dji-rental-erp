package com.dji.common;

import java.lang.annotation.*;

/**
 * 审计日志注解。
 * 用于 GET 类请求（如分账计算）等非标准 REST 操作，显式声明需要审计。
 *
 * <p>标准 POST/PUT/DELETE 请求由 AOP 自动拦截，无需此注解。
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface AuditLog {

    /** 模块名称，如 "分账管理" */
    String module();

    /** 操作名称，如 "分账计算" */
    String action();

    /** 操作目标 SpEL 表达式。默认取第一个方法参数。
     *  例：'#id' 取 id 参数，'#order.orderNo' 取嵌套属性 */
    String target() default "";

    /** 详情 SpEL 表达式 */
    String detail() default "";
}
