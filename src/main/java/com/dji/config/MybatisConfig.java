package com.dji.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.BlockAttackInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.dji.security.LoginUser;
import com.dji.security.TokenService;
import org.apache.ibatis.reflection.MetaObject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import javax.servlet.http.HttpServletRequest;
import java.time.LocalDateTime;

@Configuration
public class MybatisConfig {

    @Autowired
    private TokenService tokenService;

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
        interceptor.addInnerInterceptor(new BlockAttackInnerInterceptor());
        return interceptor;
    }

    @Bean
    public MyBatisSlowQueryInterceptor mybatisSlowQueryInterceptor(com.dji.service.OperationMetricsService operationMetricsService) {
        return new MyBatisSlowQueryInterceptor(operationMetricsService);
    }

    @Bean
    public MetaObjectHandler metaObjectHandler() {
        return new MetaObjectHandler() {

            private Long getCurrentUserId() {
                try {
                    ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
                    if (attrs == null) return null;
                    HttpServletRequest request = attrs.getRequest();
                    LoginUser loginUser = tokenService.getLoginUser(request);
                    return loginUser != null ? loginUser.getId() : null;
                } catch (Exception e) {
                    return null;
                }
            }

            private String getCurrentUserName() {
                try {
                    ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
                    if (attrs == null) return null;
                    HttpServletRequest request = attrs.getRequest();
                    LoginUser loginUser = tokenService.getLoginUser(request);
                    if (loginUser == null) return null;
                    return loginUser.getName() != null ? loginUser.getName() : loginUser.getUsername();
                } catch (Exception e) {
                    return null;
                }
            }

            @Override
            public void insertFill(MetaObject metaObject) {
                this.strictInsertFill(metaObject, "createTime", LocalDateTime.class, LocalDateTime.now());
                this.strictInsertFill(metaObject, "modifyTime", LocalDateTime.class, LocalDateTime.now());
                Long userId = getCurrentUserId();
                if (userId != null) {
                    this.strictInsertFill(metaObject, "createUser", Long.class, userId);
                    this.strictInsertFill(metaObject, "modifyUser", Long.class, userId);
                }
                String userName = getCurrentUserName();
                if (userName != null) {
                    this.strictInsertFill(metaObject, "operatorName", String.class, userName);
                }
            }

            @Override
            public void updateFill(MetaObject metaObject) {
                this.strictUpdateFill(metaObject, "modifyTime", LocalDateTime.class, LocalDateTime.now());
                Long userId = getCurrentUserId();
                if (userId != null) {
                    this.strictUpdateFill(metaObject, "modifyUser", Long.class, userId);
                }
            }
        };
    }
}
