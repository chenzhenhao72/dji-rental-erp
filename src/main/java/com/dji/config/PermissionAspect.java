package com.dji.config;

import com.dji.common.RequiresPermission;
import com.dji.common.RequiresAnyPermission;
import com.dji.security.TokenService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import org.springframework.util.ClassUtils;
import javax.servlet.http.HttpServletResponse;
import java.lang.reflect.Method;
import java.util.Set;

@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
public class PermissionAspect {

    private final TokenService tokenService;

    @Around("@annotation(com.dji.common.RequiresPermission)")
    public Object checkPermission(ProceedingJoinPoint pjp) throws Throwable {
        Method method = ((MethodSignature) pjp.getSignature()).getMethod();
        // 解析到目标类的方法（CGLIB 代理下 getMethod() 返回的是代理类方法，没有注解）
        Method targetMethod = ClassUtils.getMostSpecificMethod(method, pjp.getTarget().getClass());
        RequiresPermission rp = targetMethod.getAnnotation(RequiresPermission.class);
        if (rp == null) return pjp.proceed();

        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) return pjp.proceed();

        Set<String> permissions = (Set<String>) attrs.getRequest().getAttribute("permissions");
        if (permissions != null && permissions.contains(rp.value())) {
            return pjp.proceed();
        }

        HttpServletResponse response = attrs.getResponse();
        if (response != null) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"code\":403,\"msg\":\"无权限访问\",\"data\":null}");
        }
        return null;
    }

    @Around("@annotation(com.dji.common.RequiresAnyPermission)")
    public Object checkAnyPermission(ProceedingJoinPoint pjp) throws Throwable {
        Method method = ((MethodSignature) pjp.getSignature()).getMethod();
        Method targetMethod = ClassUtils.getMostSpecificMethod(method, pjp.getTarget().getClass());
        RequiresAnyPermission rp = targetMethod.getAnnotation(RequiresAnyPermission.class);
        if (rp == null) return pjp.proceed();

        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) return pjp.proceed();
        Set<String> permissions = (Set<String>) attrs.getRequest().getAttribute("permissions");
        if (permissions != null) {
            for (String permission : rp.value()) {
                if (permissions.contains(permission)) return pjp.proceed();
            }
        }
        HttpServletResponse response = attrs.getResponse();
        if (response != null) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"code\":403,\"msg\":\"无权限访问\",\"data\":null}");
        }
        return null;
    }
}
