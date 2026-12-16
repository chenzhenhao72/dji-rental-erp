package com.dji.service.scan;
import com.dji.config.ScanWorkbenchProperties;
import com.dji.entity.*;
import com.dji.repository.NiuniuOrderSnapshotRepository;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.*;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/** Covers the nontransactional legacy remote entries; transactional legacy mutations use the SQL guard. */
@Aspect @Component
@org.springframework.core.annotation.Order(org.springframework.core.Ordered.HIGHEST_PRECEDENCE + 100)
public class ScanLegacyCloseoutAspect {
    private final ScanWorkbenchService workbench;
    private final ScanWorkbenchProperties properties;
    private final NiuniuOrderSnapshotRepository snapshots;
    public ScanLegacyCloseoutAspect(@Lazy ScanWorkbenchService workbench,ScanWorkbenchProperties properties,NiuniuOrderSnapshotRepository snapshots) {
        this.workbench=workbench;this.properties=properties;this.snapshots=snapshots;
    }
    @Around("execution(* com.dji.service.RentalOrderCloseoutService.complete(..))")
    public Object closeout(ProceedingJoinPoint call) throws Throwable {
        if(!properties.guardEnabled() || ScanMutationContext.active())return call.proceed();
        return workbench.legacyOperation((Long)call.getArgs()[0],(Long)call.getArgs()[1],true,call::proceed);
    }
    @Around("execution(* com.dji.service.NiuniuOrderService.completeOrder(..)) || execution(* com.dji.service.NiuniuOrderService.completeLinkedRentalOrder(..))")
    public Object deposit(ProceedingJoinPoint call) throws Throwable {
        if(!properties.guardEnabled() || ScanMutationContext.active())return call.proceed();
        Object argument=call.getArgs()[0];Long orderId;
        if(argument instanceof RentalOrder)orderId=((RentalOrder)argument).getId();
        else {NiuniuOrderSnapshot snapshot=snapshots.selectById((Long)argument);orderId=snapshot==null?null:snapshot.getRentalOrderId();}
        if(orderId==null)return call.proceed();
        com.dji.service.NiuniuOrderService target=(com.dji.service.NiuniuOrderService)call.getTarget();
        Runnable entryPreflight=()->{
            if(argument instanceof RentalOrder)target.preflightLinkedRentalOrderCompletion((RentalOrder)argument);
            else target.preflightCompleteOrder((Long)argument);
        };
        return workbench.legacyOperation(orderId,null,false,entryPreflight,call::proceed);
    }
    @Around("execution(* com.dji.service.XianguanjiaOrderSyncService.ship(..))")
    public Object ship(ProceedingJoinPoint call) throws Throwable {
        if(!properties.guardEnabled() || ScanMutationContext.active())return call.proceed();
        com.dji.service.XianguanjiaOrderSyncService target=(com.dji.service.XianguanjiaOrderSyncService)call.getTarget();
        Object[] args=call.getArgs();String orderNo=(String)args[0];
        XianguanjiaOrder source=target.requireByOrderNo(orderNo);Long orderId=source.getRentalOrderId();
        if(orderId==null)return call.proceed();
        java.util.Map<String,Object> payload=new java.util.LinkedHashMap<>();
        payload.put("sourceOrderNo",orderNo);payload.put("expressCode",args[1]);payload.put("expressName",args[2]);
        payload.put("waybillNo",args[3]);payload.put("senderAddressId",args[4]);
        Runnable preflight=()->{
            if(!orderId.equals(target.requireByOrderNo(orderNo).getRentalOrderId()))throw new IllegalArgumentException("来源订单关联已变化，请重新操作");
            target.preflightShipForScan(orderNo,(String)args[1],(String)args[2],(String)args[3],(Long)args[4]);
        };
        return workbench.legacyShipment(orderId,payload,preflight,call::proceed);
    }

}
