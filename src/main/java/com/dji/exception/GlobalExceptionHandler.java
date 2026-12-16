package com.dji.exception;

import com.dji.common.Result;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.BindException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;

import javax.validation.ConstraintViolation;
import javax.validation.ConstraintViolationException;
import java.util.stream.Collectors;

/**
 * 全局统一异常处理，所有接口的异常都返回 Result 格式。
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /** 参数校验失败（如 @NotBlank、@Validated 等） */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public Result<Void> handleValidation(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                .findFirst()
                .orElse("参数校验失败");
        return Result.fail(message);
    }

    /** 业务参数校验 */
    @ExceptionHandler(IllegalArgumentException.class)
    public Result<Void> handleIllegalArgument(IllegalArgumentException e) {
        return Result.fail(e.getMessage());
    }

    /** 数据库唯一键是并发校验的最后一道防线；不要把约束名/SQL 返回给页面。 */
    @ExceptionHandler(DuplicateKeyException.class)
    public Result<Void> handleDuplicateKey(DuplicateKeyException e) {
        log.warn("并发唯一键冲突: {}", e.getMostSpecificCause() == null ? e.getMessage() : e.getMostSpecificCause().getMessage());
        return Result.fail("数据已被并发修改，请刷新后重试");
    }

    /** 事务异常友好提示（避免暴露底层 rollback-only 英文） */
    @ExceptionHandler(org.springframework.transaction.TransactionException.class)
    public Result<Void> handleTransactionException(org.springframework.transaction.TransactionException e) {
        log.warn("事务处理异常: {}", e.getMessage(), e);
        Throwable root = org.springframework.core.NestedExceptionUtils.getMostSpecificCause(e);
        if (root != null && org.springframework.util.StringUtils.hasText(root.getMessage())
                && !(root instanceof org.springframework.transaction.TransactionException)) {
            return Result.fail(root.getMessage());
        }
        return Result.fail("数据处理发生冲突已自动回滚，请刷新页面核对后重试");
    }

    /** 业务运行时异常 */
    @ExceptionHandler(RuntimeException.class)
    public Result<Void> handleRuntime(RuntimeException e) {
        return com.dji.service.scan.CompletionRecoveryErrors.handledFailure(e);
    }

    /**
     * 闲鱼卖家会话过期。
     *
     * <p>这是上游卖家中心 Cookie 的登录态，不是当前 ERP 用户的 JWT 登录态；
     * 返回 401 会被前端通用拦截器误判为 ERP 登录过期并清空当前用户会话。
     */
    @ExceptionHandler(SellerSessionExpiredException.class)
    public Result<Void> handleSellerSessionExpired(SellerSessionExpiredException e) {
        log.warn("闲鱼卖家会话过期: {}", e.getMessage());
        return Result.fail(e.getMessage());
    }

    /** 闲鱼卖家权限不足 */
    @ExceptionHandler(SellerPermissionDeniedException.class)
    public Result<Void> handleSellerPermissionDenied(SellerPermissionDeniedException e) {
        log.warn("闲鱼卖家权限不足: {}", e.getMessage());
        return Result.fail(e.getMessage());
    }

    /** 参数绑定异常 */
    @ExceptionHandler(BindException.class)
    public Result<Void> handleBind(BindException e) {
        String msg = e.getFieldErrors().stream()
                .map(FieldError::getDefaultMessage)
                .collect(Collectors.joining("；"));
        return Result.fail(msg);
    }

    /** 路径参数类型不匹配 */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public Result<Void> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        return Result.fail("参数类型错误：" + e.getName());
    }

    /** 缺少请求参数 */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public Result<Void> handleMissing(MissingServletRequestParameterException e) {
        return Result.fail("缺少参数：" + e.getParameterName());
    }

    /** 约束校验异常 */
    @ExceptionHandler(ConstraintViolationException.class)
    public Result<Void> handleConstraint(ConstraintViolationException e) {
        String msg = e.getConstraintViolations().stream()
                .map(ConstraintViolation::getMessage)
                .collect(Collectors.joining("；"));
        return Result.fail(msg);
    }

    /** 请求方法不支持 */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public Result<Void> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
        return Result.fail("不支持的请求方法：" + e.getMethod());
    }

    /** 404 */
    @ExceptionHandler(NoHandlerFoundException.class)
    public Result<Void> handleNotFound(NoHandlerFoundException e) {
        return Result.fail("接口不存在：" + e.getRequestURL());
    }

    /** 兜底 */
    @ExceptionHandler(Exception.class)
    public Result<Void> handleException(Exception e) {
        log.error("未捕获异常", e);
        return Result.fail("系统繁忙，请稍后再试");
    }
}
