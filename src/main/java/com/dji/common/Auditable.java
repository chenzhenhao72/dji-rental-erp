package com.dji.common;

import java.lang.annotation.*;

/**
 * 审计日志注解。
 * POST/PUT/DELETE 由 AOP 自动拦截，GET 类写操作需显式加此注解。
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Auditable {

    /** 模块名称 */
    String module();

    /** 操作名称 */
    String action();

    /** 操作目标，支持 SpEL（如 "#id"、"#month"） */
    String target() default "";

    /** 详情，支持 SpEL */
    String detail() default "";

    /**
     * 操作人。默认自动从当前登录用户获取。
     * 仅在无法获取时指定，如登录操作。
     */
    String operator() default "";
}
