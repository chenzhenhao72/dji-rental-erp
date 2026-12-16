package com.dji.service.scan;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.dji.common.dto.*;
import com.dji.common.vo.CompletionRecoveryVO;
import com.dji.entity.*;
import com.dji.repository.*;
import com.dji.security.*;
import com.dji.service.*;
import com.fasterxml.jackson.databind.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;

/**
 * Audit-backed recovery of ONE original completion reservation.
 * Pure remote reads/effects are outside transactions. Claims never clear active keys;
 * local closeout + deposit + success + audit commit together. PROCESSING is never reclaimed.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CompletionRecoveryService {
    private final RentalOrderRepository orders;
    private final EquipmentRepository equipment;
    private final ScanActionJournalRepository journal;
    private final NiuniuOrderSnapshotRepository snapshots;
    private final CompletionRecoveryAuditRepository audits;
    private final RentalOrderService lifecycle;
    private final NiuniuApiClient api;
    private final ObjectMapper json;
    private final PlatformTransactionManager transactionManager;
    private final CompletionRecoveryLockRepository locks;
    private final UserRepository users;
    private final ScanWorkbenchService scanner;
    @Value("${scan.completion-recovery-enabled:true}")
    private boolean enabled=true;
    private static final Set<String> ACTIONS=new HashSet<>(Arrays.asList("COMPLETE","LEGACY_COMPLETE","LEGACY_DEPOSIT_COMPLETE"));
    private static final String CHANGED="记录已变化，请重新核对";

    /** Local-only read for refresh/client disconnect; never queries or clears the provider reservation. */
    public CompletionRecoveryVO pending(Long orderId) {
        requirePermission();RentalOrder requested=accessible(orders.findById(orderId));
        ScanActionJournal record=journal.findActiveByOrderId(orderId);
        if(record==null && requested.getEquipmentId()!=null)record=journal.findActiveByEquipmentId(requested.getEquipmentId());
        if(record==null || !ACTIONS.contains(record.getAction()))return null;
        RentalOrder original=orders.findById(record.getOrderId());
        if(original==null || Boolean.TRUE.equals(original.getDeleteStatus()) || !DataScope.canViewOrder(original))return null;
        CompletionRecoveryVO v=new CompletionRecoveryVO();v.setRequestId(record.getRequestId());v.setOrderId(record.getOrderId());
        v.setAction(record.getAction());v.setStatus(record.getStatus());v.setNextAction("NONE");
        v.setOccurredAt(record.getCreatedAt()==null?null:record.getCreatedAt().toString());
        v.setMessage("完单结果待核对，原订单及设备占用已保留，请查询原请求");
        return v;
    }
    public CompletionRecoveryVO check(Long orderId,CompletionRecoveryCheckDTO request) {
        requirePermission(); outsideTransaction(); uuid(request==null?null:request.getRequestId(),"requestId");
        Bound initial=tx().execute(s -> lock(orderId,request.getRequestId()));
        if(!"UNKNOWN".equals(initial.record.getStatus())) {
            CompletionRecoveryVO v=view(initial,"NONE","当前请求仍在执行或已处理，保留保护记录，不接管执行中的请求");
            v.setRemoteState("NOT_QUERIED"); return v;
        }
        String version=version(initial);
        Remote remote=query(initial);
        return tx().execute(s -> {
            Bound current=lock(orderId,request.getRequestId());
            require(version.equals(version(current)),CHANGED);
            CompletionRecoveryVO result=view(current,remote.nextAction,remote.message);
            result.setRemoteState(remote.state); result.setRecordVersion(version);
            Map<String,Object> proof=new LinkedHashMap<>();
            proof.put("requestId",request.getRequestId());proof.put("orderId",orderId);
            proof.put("actorId",SecurityUtils.getCurrentUserId());proof.put("recordVersion",version);
            proof.put("remoteState",remote.state);proof.put("nextAction",remote.nextAction);
            proof.put("observedAt",now().toString());proof.put("originalAction",current.record.getAction());
            result.setCheckId(audit("CHECK",orderId,proof).getId());
            return result;
        });
    }

    public CompletionRecoveryVO resume(Long orderId,CompletionRecoveryContinueDTO request) {
        requirePermission(); outsideTransaction();
        require(request!=null,"恢复内容为空");uuid(request.getRequestId(),"requestId");uuid(request.getIdempotencyKey(),"幂等键");
        // Replaying an audited attempt does not depend on later business edits. It still
        // requires current permissions/scope and the immutable original request identity.
        CompletionRecoveryVO replay=replay(orderId,request);
        if(replay!=null)return replay;
        Claim claim=tx().execute(s -> claim(orderId,request));
        if(claim.replay!=null)return claim.replay;
        Bound reserved=claim.bound;
        // No transaction or row lock is retained across these calls.
        try {
            Remote latest=query(reserved);
            if("COMPLETED".equals(latest.state)) {
                // Only repair local facts; never unfreeze again.
            } else if("ACTIVE".equals(latest.state) && "RETRY_REMOTE".equals(claim.nextAction)
                    && Boolean.TRUE.equals(request.getOriginalNotCompletedConfirmed())) {
                // The fresh read is outside the transaction and may take time. Recheck
                // all local conditions under the same lock order before the irreversible effect.
                tx().execute(s -> {
                    Bound current=lock(orderId,request.getRequestId());
                    require("PROCESSING".equals(current.record.getStatus()) && claim.businessVersion.equals(businessVersion(current)),CHANGED);
                    preflight(current,request);
                    return null;
                });
                api.unfreezeOrder(reserved.snapshot.getNiuniuAccountId(),reserved.snapshot.getExternalId());
            } else {
                return failAttempt(orderId,request,"远端状态仍待核对，本次未再次完结免押，请重新核对");
            }
            try(ScanMutationContext ignored=ScanMutationContext.enter(request.getRequestId(),orderId)) {
                return tx().execute(s -> {
                    Bound current=lock(orderId,request.getRequestId());
                    require("PROCESSING".equals(current.record.getStatus()),CHANGED);
                    require(claim.businessVersion.equals(businessVersion(current)),CHANGED);
                    preflight(current,request);
                    if(snapshots.reconcileCompletion(current.snapshot.getId(),current.snapshot.getVersion(),"COMPLETED",2)!=1)
                        throw new IllegalStateException(CHANGED);
                    // Keep standalone deposit recovery independent of rental closeout.
                    if(orders.update(null,new LambdaUpdateWrapper<RentalOrder>().eq(RentalOrder::getId,orderId)
                            .set(RentalOrder::getDepositStatus,"RETURNED"))!=1)
                        throw new IllegalStateException("免押状态保存失败");
                    if(!"LEGACY_DEPOSIT_COMPLETE".equals(current.record.getAction())) {
                        if("COMPLETE".equals(current.record.getAction()))scanner.applyRecoveredCompletionEvidence(current.order,current.record,request.getHolderUserId());
                        lifecycle.complete(orderId,request.getHolderUserId());
                    }
                    RentalOrder updated=accessible(orders.findById(orderId));
                    CompletionRecoveryVO result=view(current,"NONE","核对恢复已完成");
                    result.setStatus("SUCCEEDED");result.setRemoteState("COMPLETED");
                    auditResult(request,orderId,result);
                    if(journal.succeed(request.getRequestId(),updated.getStatus(),"管理员核对恢复已完成")!=1)
                        throw new IllegalStateException("原请求完成记录保存失败");
                    return result;
                });
            }
        } catch(RuntimeException error) {
            log.warn("完单恢复保留保护 requestId={} errorType={}",request.getRequestId(),error.getClass().getSimpleName());
            return failAttempt(orderId,request,CHANGED.equals(error.getMessage())?CHANGED:"恢复结果待核对，已保留原占用；请重新核对，不要重复完结");
        }
    }

    private CompletionRecoveryVO replay(Long orderId,CompletionRecoveryContinueDTO request) {
        accessible(orders.findById(orderId));
        AuditLog claimed=audits.findRecoveryEvent(request.getRequestId(),request.getIdempotencyKey(),"CLAIM");
        if(claimed==null)return null;
        require(payloadHash(request).equals(read(claimed).path("payloadHash").asText()),"幂等键已用于不同恢复内容，请核对");
        ScanActionJournal record=journal.findByRequestId(request.getRequestId());
        require(record!=null && Objects.equals(orderId,record.getOrderId()),"原请求不匹配，请核对");
        AuditLog result=audits.findRecoveryEvent(request.getRequestId(),request.getIdempotencyKey(),"RESULT");
        if(result!=null)return json.convertValue(read(result).path("result"),CompletionRecoveryVO.class);
        CompletionRecoveryVO v=new CompletionRecoveryVO();v.setRequestId(record.getRequestId());v.setOrderId(orderId);
        v.setAction(record.getAction());v.setStatus(record.getStatus());v.setNextAction("NONE");
        v.setOccurredAt(record.getCreatedAt()==null?null:record.getCreatedAt().toString());
        v.setMessage("原恢复请求已受理，请查询原请求；不重复发送完结请求");return v;
    }
    private Claim claim(Long orderId,CompletionRecoveryContinueDTO request) {
        Bound current=lock(orderId,request.getRequestId());
        String content=payloadHash(request);
        AuditLog previous=audits.findRecoveryEvent(request.getRequestId(),request.getIdempotencyKey(),"CLAIM");
        if(previous!=null) {
            require(content.equals(read(previous).path("payloadHash").asText()),"幂等键已用于不同恢复内容，请核对");
            AuditLog result=audits.findRecoveryEvent(request.getRequestId(),request.getIdempotencyKey(),"RESULT");
            CompletionRecoveryVO replay=result==null?view(current,"NONE","原恢复请求已受理，请查询原请求"):
                    json.convertValue(read(result).path("result"),CompletionRecoveryVO.class);
            return new Claim(current,null,null,replay);
        }
        require("UNKNOWN".equals(current.record.getStatus()),"仅待核对的完单异常可恢复；执行中的请求不接管");
        AuditLog proof=request.getCheckId()==null?null:audits.findRecoveryCheck(request.getCheckId());
        require(proof!=null,"请先核对原请求");
        JsonNode check=read(proof);
        require(Objects.equals(String.valueOf(orderId),check.path("orderId").asText())
                && request.getRequestId().equals(check.path("requestId").asText())
                && String.valueOf(SecurityUtils.getCurrentUserId()).equals(check.path("actorId").asText()),"核对记录不匹配，请重新核对");
        require(Objects.equals(request.getRecordVersion(),check.path("recordVersion").asText())
                && version(current).equals(request.getRecordVersion()),CHANGED);
        String next=check.path("nextAction").asText();
        require("LOCAL_ONLY".equals(next) || "RETRY_REMOTE".equals(next),"远端结果未明确，请继续核对");
        require(Boolean.TRUE.equals(request.getDeviceRecoveredConfirmed()),"请确认设备已收回、验机无误且无需继续扣款");
        if("RETRY_REMOTE".equals(next))require(Boolean.TRUE.equals(request.getOriginalNotCompletedConfirmed()),"请明确核实原请求未成功，再继续完单");
        preflight(current,request);
        String business=businessVersion(current);
        if(journal.claimRecovery(request.getRequestId())!=1)throw new IllegalArgumentException(CHANGED);
        Map<String,Object> detail=new LinkedHashMap<>();
        detail.put("requestId",request.getRequestId());detail.put("orderId",orderId);
        detail.put("idempotencyKey",request.getIdempotencyKey());detail.put("payloadHash",content);
        detail.put("checkId",request.getCheckId());detail.put("recordVersion",request.getRecordVersion());
        detail.put("holderUserId",request.getHolderUserId());detail.put("deviceRecoveredConfirmed",true);
        detail.put("originalNotCompletedConfirmed",request.getOriginalNotCompletedConfirmed());
        detail.put("businessVersion",business);detail.put("nextAction",next);audit("CLAIM",orderId,detail);
        return new Claim(current,next,business,null);
    }

    private CompletionRecoveryVO failAttempt(Long orderId,CompletionRecoveryContinueDTO request,String message) {
        try {
            return tx().execute(s -> {
                Bound current=lock(orderId,request.getRequestId());
                // A failure audit and UNKNOWN are one atomic write; never clear exclusion here.
                require(journal.markUnknown(request.getRequestId(),message)==1,"原请求保护记录已变化");
                CompletionRecoveryVO result=view(current,"NONE",message);result.setStatus("UNKNOWN");result.setRemoteState("UNCERTAIN");
                auditResult(request,orderId,result);return result;
            });
        } catch(RuntimeException persistenceFailure) {
            log.warn("恢复异常结果持久化失败，原保护仍保留 requestId={} errorType={}",
                    request.getRequestId(),persistenceFailure.getClass().getSimpleName());
            CompletionRecoveryVO v=new CompletionRecoveryVO();v.setRequestId(request.getRequestId());v.setOrderId(orderId);
            v.setStatus("PROCESSING");v.setNextAction("NONE");v.setMessage("结果记录尚待核对，原保护仍保留，请查询原请求");
            return v;
        }
    }

    private Bound lock(Long orderId,String requestId) {
        RentalOrder first=accessible(orders.findById(orderId));
        require(first.getEquipmentId()!=null,"订单未绑定设备，请先核对");
        require(locks.lockEquipment(first.getEquipmentId())!=null && locks.lockOrder(orderId)!=null,CHANGED);
        RentalOrder order=accessible(orders.findById(orderId));
        require(Objects.equals(first.getEquipmentId(),order.getEquipmentId()),CHANGED);
        Equipment device=equipment.findById(order.getEquipmentId());
        require(device!=null && !Boolean.TRUE.equals(device.getDeleteStatus()),"设备不存在，请核对");
        require(order.getNiuniuSnapshotId()!=null,"订单未绑定牛牛免押快照");
        NiuniuOrderSnapshot snapshot=snapshots.findByIdForUpdate(order.getNiuniuSnapshotId());
        ScanActionJournal record=journal.findByRequestIdForUpdate(requestId);
        require(record!=null && Objects.equals(orderId,record.getOrderId()) && Objects.equals(order.getEquipmentId(),record.getEquipmentId()),
                "原请求不匹配，请核对");
        require(ACTIONS.contains(record.getAction()),"此操作不属于完单恢复，请使用原业务核对流程");
        require(snapshot!=null && !Boolean.TRUE.equals(snapshot.getDeleteStatus())
                && Objects.equals(snapshot.getRentalOrderId(),orderId)
                && Objects.equals(snapshot.getNiuniuAccountId(),order.getNiuniuAccountId())
                && Objects.equals(snapshot.getExternalOrderNo(),order.getNiuniuDepositNo())
                && snapshot.getNiuniuAccountId()!=null && snapshot.getExternalId()!=null
                && !snapshot.getExternalId().trim().isEmpty() && snapshot.getVersion()!=null,"牛牛关联已变化，请重新核对");
        if("UNKNOWN".equals(record.getStatus()) || "PROCESSING".equals(record.getStatus()))
            require(Objects.equals(record.getActiveOrderId(),orderId)
                    && Objects.equals(record.getActiveEquipmentId(),order.getEquipmentId()),"原占用保护不匹配，请核对");
        return new Bound(order,device,snapshot,record);
    }

    private void preflight(Bound bound,CompletionRecoveryContinueDTO request) {
        if("LEGACY_DEPOSIT_COMPLETE".equals(bound.record.getAction()))return;
        User holder=request.getHolderUserId()==null?null:users.findById(request.getHolderUserId());
        require(holder!=null && Boolean.TRUE.equals(holder.getStatus()) && !Boolean.TRUE.equals(holder.getDeleteStatus()),"请选择有效设备持有人");
        lifecycle.preflightComplete(bound.order.getId(),request.getHolderUserId());
        if("COMPLETE".equals(bound.record.getAction()))scanner.preflightRecoveredCompletion(bound.order,bound.device,bound.record,request.getHolderUserId());
    }

    private Remote query(Bound bound) {
        try {
            JsonNode node=api.getOrderDetail(bound.snapshot.getNiuniuAccountId(),bound.snapshot.getExternalId());
            if(node==null || !node.isObject())return Remote.unknown();
            JsonNode status=node.path("status");
            // No coercion of null/boolean/object to a seemingly valid business state.
            if(status.isIntegralNumber() || (status.isTextual() && status.asText().matches("[012]"))) {
                if(status.asInt()==2)return new Remote("COMPLETED","LOCAL_ONLY","牛牛已完结，确认后仅补本地记录，不再次发送完结请求");
                if(status.asInt()==1)return new Remote("ACTIVE","RETRY_REMOTE","牛牛仍进行中；请人工核实原请求未成功，继续时将再次查证");
            }
        } catch(RuntimeException error) {
            log.warn("完单纯查询失败 requestId={} errorType={}",bound.record.getRequestId(),error.getClass().getSimpleName());
        }
        return Remote.unknown();
    }

    private String version(Bound b) {
        AuditLog last=audits.findLatestClaim(b.record.getRequestId());
        return hash(businessVersion(b)+"|"+write(b.record)+"|"+(last==null?"":last.getId()));
    }
    private String businessVersion(Bound b) {
        return hash(persisted(b.order)+"|"+persisted(b.device)+"|"+persisted(b.snapshot));
    }
    private String persisted(Object entity) {
        SortedMap<String,String> data=new TreeMap<>();
        for(Class<?> type=entity.getClass();type!=null && type!=Object.class;type=type.getSuperclass())
            for(Field f:type.getDeclaredFields()) {
                if(java.lang.reflect.Modifier.isStatic(f.getModifiers()))continue;
                TableField annotation=f.getAnnotation(TableField.class);
                if(annotation!=null && !annotation.exist())continue;
                try {f.setAccessible(true);Object value=f.get(entity);data.put(f.getName(),value==null?null:String.valueOf(value));}
                catch(IllegalAccessException e){throw new IllegalStateException("版本校验失败",e);}
            }
        return write(data);
    }
    private String payloadHash(CompletionRecoveryContinueDTO request) {return hash(write(request));}
    private CompletionRecoveryVO view(Bound b,String next,String message) {
        CompletionRecoveryVO v=new CompletionRecoveryVO();v.setRequestId(b.record.getRequestId());v.setOrderId(b.order.getId());
        v.setAction(b.record.getAction());v.setStatus(b.record.getStatus());v.setNextAction(next);v.setMessage(message);
        v.setOccurredAt(b.record.getCreatedAt()==null?null:b.record.getCreatedAt().toString());return v;
    }
    private AuditLog audit(String action,Long orderId,Map<String,Object> detail) {
        AuditLog row=new AuditLog();row.setModule("完单异常恢复");row.setAction(action);row.setTarget("订单 ID "+orderId);row.setDetail(write(detail));
        row.setCreateTime(now());row.setModifyTime(now());row.setCreateUser(SecurityUtils.getCurrentUserId());row.setModifyUser(SecurityUtils.getCurrentUserId());
        row.setDeleteStatus(false);row.setOperatorName(SecurityUtils.getCurrentUser()==null?null:SecurityUtils.getCurrentUser().getUsername());
        if(audits.insert(row)!=1 || row.getId()==null)throw new IllegalStateException("核对审计保存失败");return row;
    }
    private void auditResult(CompletionRecoveryContinueDTO request,Long orderId,CompletionRecoveryVO result) {
        Map<String,Object> detail=new LinkedHashMap<>();detail.put("requestId",request.getRequestId());detail.put("orderId",orderId);
        detail.put("idempotencyKey",request.getIdempotencyKey());detail.put("result",result);audit("RESULT",orderId,detail);
    }
    private JsonNode read(AuditLog log) {try{return json.readTree(log.getDetail());}catch(Exception e){throw new IllegalArgumentException("核对证据格式异常，请联系管理员");}}
    private String write(Object value) {
        // Journal's date fields are explicitly converted, keeping evidence deterministic on JDK 8.
        if(value instanceof ScanActionJournal) {
            ScanActionJournal j=(ScanActionJournal)value;
            Map<String,Object> m=new LinkedHashMap<>();m.put("requestId",j.getRequestId());m.put("action",j.getAction());m.put("status",j.getStatus());
            m.put("hash",j.getPayloadHash());m.put("payload",j.getPayloadJson());m.put("updatedAt",String.valueOf(j.getUpdatedAt()));
            return write(m);
        }
        try{return json.writeValueAsString(value);}catch(Exception e){throw new IllegalStateException("核对证据序列化失败",e);}
    }
    private static String hash(String value) {try {
        StringBuilder out=new StringBuilder();for(byte b:MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)))out.append(String.format("%02x",b));return out.toString();
    }catch(Exception e){throw new IllegalStateException(e);}}
    private static void uuid(String value,String name) {try {require(value!=null && UUID.fromString(value).toString().equals(value),name+"格式错误");}catch(RuntimeException e){throw new IllegalArgumentException(name+"格式错误");}}
    private void requirePermission() {
        require(enabled,"完单恢复入口已关闭");
        require(SecurityUtils.getCurrentUserId()!=null && SecurityUtils.isAdmin()
                && SecurityUtils.hasPermission("rental-order:update") && SecurityUtils.hasPermission("niuniu:detail")
                && SecurityUtils.hasPermission("niuniu:complete"),"仅有订单修改及牛牛核对、完结权限的管理员可恢复");
    }
    private RentalOrder accessible(RentalOrder order) {require(order!=null && !Boolean.TRUE.equals(order.getDeleteStatus()) && DataScope.canViewOrder(order),"订单不存在或无权访问");return order;}
    private static void outsideTransaction(){require(!TransactionSynchronizationManager.isActualTransactionActive(),"恢复网络调用须在数据库事务外执行");}
    private TransactionTemplate tx(){TransactionTemplate t=new TransactionTemplate(transactionManager);t.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);t.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);return t;}
    private static LocalDateTime now(){return LocalDateTime.now(ZoneId.of("Asia/Shanghai"));}
    private static void require(boolean ok,String message){if(!ok)throw new IllegalArgumentException(message);}
    private static class Bound {final RentalOrder order;final Equipment device;final NiuniuOrderSnapshot snapshot;final ScanActionJournal record;
        Bound(RentalOrder o,Equipment e,NiuniuOrderSnapshot s,ScanActionJournal r){order=o;device=e;snapshot=s;record=r;}}
    private static class Claim {final Bound bound;final String nextAction,businessVersion;final CompletionRecoveryVO replay;
        Claim(Bound b,String n,String v,CompletionRecoveryVO r){bound=b;nextAction=n;businessVersion=v;replay=r;}}
    private static class Remote {final String state,nextAction,message;Remote(String s,String n,String m){state=s;nextAction=n;message=m;}
        static Remote unknown(){return new Remote("UNCERTAIN","NONE","牛牛处理中、查询失败或结果不明确，保护记录保留，请稍后再次核对");}}
}
