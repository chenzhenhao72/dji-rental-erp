package com.dji.security;

import com.dji.entity.Role;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.stream.Stream;


public class SecurityUtils {

    public static LoginUser getCurrentUser() {
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) return null;
        return (LoginUser) attrs.getRequest().getAttribute("loginUser");
    }

    public static Long getCurrentUserId() {
        LoginUser user = getCurrentUser();
        return user != null ? user.getId() : null;
    }

    @SuppressWarnings("unchecked")
    public static java.util.Set<String> getCurrentPermissions() {
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) return java.util.Collections.emptySet();
        java.util.Set<String> perms = (java.util.Set<String>) attrs.getRequest().getAttribute("permissions");
        return perms != null ? perms : java.util.Collections.emptySet();
    }

    public static boolean hasPermission(String permission) {
        return getCurrentPermissions().contains(permission);
    }

    @SuppressWarnings("unchecked")
    public static List<Role> getCurrentRoles() {
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) return java.util.Collections.emptyList();
        List<com.dji.entity.Role> roles = (List<com.dji.entity.Role>) attrs.getRequest().getAttribute("roles");
        return roles != null ? roles : java.util.Collections.emptyList();
    }

    /** 判断当前用户是否为管理员角色（角色名以 "管理员" 或 "admin" 结尾） */
    public static boolean isAdmin() {
        Stream<Role> stream = getCurrentRoles().stream();
        return stream.anyMatch(r ->
            "管理员".equals(r.getName()) || "admin".equalsIgnoreCase(r.getName()) || "ADMIN".equalsIgnoreCase(r.getCode()));
    }
}
