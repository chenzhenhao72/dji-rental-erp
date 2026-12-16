package com.dji.common;

import java.lang.annotation.*;

/** Requires at least one of the listed permissions. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RequiresAnyPermission {
    String[] value();
}
