package com.dji.service.scan;
import com.dji.common.Result;
import java.util.*;
import java.util.regex.*;
/** Compatibility envelope with a stable business code; nested MyBatis causes are inspected, not rendered. */
public final class CompletionRecoveryErrors {
    private CompletionRecoveryErrors(){}
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(CompletionRecoveryErrors.class);
    /** One safe runtime-handler entry; the production class can preserve its unrelated handlers. */
    public static Result<Void> handledFailure(RuntimeException error) {
        LOG.warn("业务异常类型={} 待核对={}",error.getClass().getSimpleName(),pending(error));
        return failure(error);
    }
    private static final Pattern ID=Pattern.compile("requestId=([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})");
    public static Map<String,Object> pending(Throwable error) {
        Set<Throwable> seen=Collections.newSetFromMap(new IdentityHashMap<Throwable,Boolean>());
        for(Throwable cause=error;cause!=null && seen.add(cause);cause=cause.getCause()) {
            String requestId=null, time=null;
            Long orderId=null;String action=null;
            if(cause instanceof ScanPendingReviewException) {
                ScanPendingReviewException e=(ScanPendingReviewException)cause;
                requestId=e.getRequestId(); time=e.getOccurredAt()==null?null:e.getOccurredAt().toString();
                orderId=e.getOrderId();action=e.getAction();
            } else if(cause instanceof ScanOperationBusyException) {
                ScanOperationBusyException e=(ScanOperationBusyException)cause;
                requestId=e.getRequestId(); time=e.getOccurredAt()==null?null:e.getOccurredAt().toString();
                orderId=e.getOrderId();action=e.getAction();
                if(requestId==null) {Matcher m=ID.matcher(String.valueOf(e.getMessage()));if(m.find())requestId=m.group(1);}
            } else continue;
            Map<String,Object> data=new LinkedHashMap<>();
            data.put("reasonCode","ORDER_ACTION_PENDING_REVIEW");data.put("requestId",requestId);data.put("occurredAt",time);
            if(orderId!=null)data.put("orderId",orderId);
            if(action!=null)data.put("action",action);
            return data;
        }
        return null;
    }
    @SuppressWarnings({"unchecked","rawtypes"})
    public static <T> Result<T> failure(RuntimeException error) {
        Map<String,Object> info=pending(error);
        if(info!=null) {
            Result result=Result.fail("订单或设备存在待核对操作，请查询原请求并由管理员核对处理");
            result.setData(info);return (Result<T>)result;
        }
        for(Throwable e=error;e!=null;e=e.getCause()) {
            if(e instanceof org.apache.ibatis.exceptions.PersistenceException || e instanceof org.springframework.dao.DataAccessException)
                return Result.fail("数据处理异常，请刷新后核对；如仍有异常请联系管理员");
        }
        return Result.fail(error.getMessage()==null?"操作失败，请联系管理员核对":error.getMessage());
    }
}
