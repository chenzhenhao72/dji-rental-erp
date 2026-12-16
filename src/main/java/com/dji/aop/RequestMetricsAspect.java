package com.dji.aop;

import com.dji.common.Result;
import com.dji.service.OperationMetricsService;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Pointcut;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

import javax.servlet.http.HttpServletRequest;

@Slf4j
@Aspect
@Component
public class RequestMetricsAspect {

    private final OperationMetricsService operationMetricsService;

    public RequestMetricsAspect(OperationMetricsService operationMetricsService) {
        this.operationMetricsService = operationMetricsService;
    }

    @Pointcut("execution(* com.dji.controller..*(..))")
    public void controllerMethod() {
    }

    @Around("controllerMethod()")
    public Object aroundController(ProceedingJoinPoint joinPoint) throws Throwable {
        long start = System.currentTimeMillis();
        boolean success = true;

        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        HttpServletRequest request = attrs == null ? null : attrs.getRequest();
        String method = request != null ? request.getMethod() : "GET";
        String path = resolvePath(request);

        try {
            Object result = joinPoint.proceed();
            if (result instanceof Result) {
                success = ((Result<?>) result).getCode() == 200;
            }
            return result;
        } catch (Throwable e) {
            success = false;
            throw e;
        } finally {
            long cost = System.currentTimeMillis() - start;
            if (path != null) {
                operationMetricsService.recordApiCall(method, path, success, cost);
            }
        }
    }

    private String resolvePath(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (pattern != null && pattern.toString() != null && !pattern.toString().isEmpty()) {
            return pattern.toString();
        }
        return request.getRequestURI();
    }
}
