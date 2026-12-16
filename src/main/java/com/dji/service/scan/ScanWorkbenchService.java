package com.dji.service.scan;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.dji.common.EquipmentStatusRules;
import com.dji.common.dto.ScanActionDTO;
import com.dji.common.vo.*;
import com.dji.config.ScanWorkbenchProperties;
import com.dji.entity.*;
import com.dji.repository.*;
import com.dji.security.*;
import com.dji.service.*;
import com.fasterxml.jackson.databind.*;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

/**
 * reserve (commit) -> remote (NO DB transaction) -> local state + success (one commit).
 * Every exception after reserve is conservatively UNKNOWN. Neither GET nor POST replay executes work.
 */
@Service
@RequiredArgsConstructor
public class ScanWorkbenchService {
    private final RentalOrderRepository orders;
    private final EquipmentRepository equipment;
    private final ScanActionJournalRepository journal;
    private final UserRepository users;
    private final EquipmentDirectShipPlanRepository plans;
    private final SfShipmentRepository sf;
    private final RentalOrderService lifecycle;
    private final RentalOrderCloseoutService closeout;
    private final XianguanjiaOrderRepository xgjOrders;
    private final XianguanjiaOrderSyncService xgj;
    private final ObjectMapper json;
    private final PlatformTransactionManager transactionManager;
    private final ScanWorkbenchProperties properties;
    private final AuditLogService audit;
    private static final List<String> ACTIVE = Arrays.asList("PENDING","CONFIRMED","SHIPPED","DELIVERED","RETURNING","SENT");
    private static final Set<String> ACTIONS = new HashSet<>(Arrays.asList("SEND","SELF_PICKUP","DELIVER","RETURN","COMPLETE","INSPECTION"));

    public Map<String,Boolean> capabilities() {
        requirePermission();
        return Collections.singletonMap("enabled",properties.isEnabledFor(SecurityUtils.getCurrentUserId()));
    }

    public ScanResolveVO resolve(String intent, String codeType, String code) {
        enabled(); requireScanPermissions();
        if (!Arrays.asList("SEND","RECEIVE").contains(intent)) throw invalid("扫描意图无效");
        requireText(code,256,"扫描内容");
        ScanResolveVO result=new ScanResolveVO();
        Equipment found=null;
        LambdaQueryWrapper<RentalOrder> q=new LambdaQueryWrapper<RentalOrder>()
                .eq(RentalOrder::getDeleteStatus,false).in(RentalOrder::getStatus,ACTIVE).orderByAsc(RentalOrder::getId).last("LIMIT 101");
        if ("TRACKING".equals(codeType)) {
            if (!"RECEIVE".equals(intent)) throw invalid("运单仅用于收货查询");
            // No LIKE, no outbound tracking, no guessed order. SQL scope applied BEFORE fetching.
            q.eq(RentalOrder::getTrackingNoReturn,code);
        } else {
            if ("SN".equals(codeType)) found=equipment.findBySn(code);
            else if ("TOKEN".equals(codeType)) found=equipment.findByQrToken(code);
            else throw invalid("扫描类型无效");
            // Recheck Java equality: MySQL deployments may have case-insensitive collations.
            if (found==null || Boolean.TRUE.equals(found.getDeleteStatus())
                    || !code.equals("SN".equals(codeType)?found.getSn():found.getQrToken())) return result;
            q.eq(RentalOrder::getEquipmentId,found.getId());
        }
        DataScope.applyOrderOwnerScope(q);
        List<RentalOrder> matched=orders.selectList(q);
        result.setTruncated(matched.size()>100);
        for (RentalOrder order:matched.subList(0,Math.min(100,matched.size()))) {
            if (!DataScope.canViewOrder(order) || Boolean.TRUE.equals(order.getDeleteStatus()) || !ACTIVE.contains(order.getStatus())) continue;
            if ("TRACKING".equals(codeType) && !code.equals(order.getTrackingNoReturn())) continue;
            if (found!=null && !found.getId().equals(order.getEquipmentId())) continue;
            List<String> restrictions=new ArrayList<>();
            List<String> allowed=new ArrayList<>();
            if (direct(order)) restrictions.add("直发订单请使用原订单页专用流程；仓库扫码操作已禁用");
            else if ("CONFIRMED".equals(order.getStatus())) allowed.add("SELF".equals(order.getPickupMethod())?"SELF_PICKUP":"SEND");
            else if ("SHIPPED".equals(order.getStatus())) allowed.add("DELIVER");
            else if ("DELIVERED".equals(order.getStatus())) allowed.add("RETURN");
            else if ("RETURNING".equals(order.getStatus())) allowed.add("COMPLETE");
            if (restrictions.isEmpty() && Arrays.asList("SHIPPED","DELIVERED","RETURNING","SENT").contains(order.getStatus())) allowed.add("INSPECTION");
            allowed.removeIf(action -> "SEND".equals(intent)
                    ? !Arrays.asList("SEND","SELF_PICKUP").contains(action)
                    : Arrays.asList("SEND","SELF_PICKUP").contains(action));
            if (allowed.isEmpty() && restrictions.isEmpty()) restrictions.add("当前扫描意图无可执行操作，请检查订单状态或切换收发页签");
            result.getCandidates().add(new ScanResolveVO.Candidate(order,allowed,restrictions));
        }
        if (found!=null && !result.getCandidates().isEmpty()) result.setEquipment(new ScanResolveVO.Device(found.getId(),found.getSn(),found.getName()));
        return result;
    }

    public ScanActionVO submit(Long orderId, ScanActionDTO request) {
        enabled();requireScanPermissions(); outsideTransaction();
        checkRequest(request);
        // Replay must pass scope, even when its saved result is already terminal.
        accessible(orders.findById(orderId));
        String payload=write(request), hash=sha256(payload);
        ScanActionJournal old=journal.findByRequestId(request.getRequestId());
        if (old!=null) return replay(old,orderId,hash);
        Reservation reservation;
        try {
            reservation=tx().execute(status -> {
                RentalOrder snapshot=accessible(orders.findById(orderId));
                Equipment lockedDevice=equipment.findByIdForUpdate(snapshot.getEquipmentId());
                RentalOrder locked=accessible(orders.findByIdForUpdate(orderId));
                if (!Objects.equals(snapshot.getEquipmentId(),locked.getEquipmentId())) throw invalid("设备绑定已变化，请重新扫描");
                ScanActionJournal existing=journal.findByRequestId(request.getRequestId());
                if (existing!=null) return new Reservation(existing,false);
                if (journal.findActiveByOrderId(orderId)!=null) throw new ScanOperationBusyException("订单存在进行中或待核对操作，请先查询");
                ScanActionJournal fresh=newJournal(locked,request.getRequestId(),request.getAction(),payload,hash);
                try { preflight(locked,lockedDevice,request); }
                catch (IllegalArgumentException rejected) {
                    fresh.setStatus("REJECTED");fresh.setMessage(rejected.getMessage());
                }
                if(journal.insert(fresh)!=1) throw new IllegalStateException("请求记录保存失败");
                return new Reservation(fresh,true);
            });
        } catch (ScanOperationBusyException busy) {
            ScanActionJournal existing=journal.findByRequestId(request.getRequestId());
            if(existing!=null)return replay(existing,orderId,hash);
            // Another active request owns the resource. No effect was attempted by THIS request.
            return saveRejected(orderId,request,payload,hash,busy.getMessage());
        } catch (DataIntegrityViolationException conflict) {
            // Unique(request_id), Unique(active_order_id), Unique(active_equipment_id) are the final cross-instance gate.
            ScanActionJournal existing=journal.findByRequestId(request.getRequestId());
            if(existing!=null) return replay(existing,orderId,hash);
            throw new IllegalStateException("订单或设备已有进行中操作，请查询后再处理",conflict);
        } catch (RuntimeException wrapped) {
            // MyBatis/Spring wrap interceptor exceptions; unwrap ONLY the known no-effect busy marker.
            Throwable cause=wrapped;
            while(cause!=null && !(cause instanceof ScanOperationBusyException))cause=cause.getCause();
            if(cause==null)throw wrapped;
            ScanActionJournal existing=journal.findByRequestId(request.getRequestId());
            if(existing!=null)return replay(existing,orderId,hash);
            return saveRejected(orderId,request,payload,hash,cause.getMessage());
        }
        if (!reservation.created || "REJECTED".equals(reservation.record.getStatus())) return replay(reservation.record,orderId,hash);
        try (ScanMutationContext ignored=ScanMutationContext.enter(request.getRequestId(),orderId)) {
            try {
                performRemote(orderId,request);
                return tx().execute(status -> {
                    Equipment device=equipment.findByIdForUpdate(reservation.record.getEquipmentId());
                    RentalOrder locked=accessible(orders.findByIdForUpdate(orderId));
                    // This repeat gate never submits remote work. All legacy mutations are excluded by the journal guard.
                    preflight(locked,device,request);
                    applyEvidence(locked,request);
                    switch(request.getAction()) {
                        case "SEND": lifecycle.send(orderId,request.getTrackingNoSend(),request.getSendEstimateDays(),request.getSendCost(),
                                request.getXianguanjiaExpressCode(),request.getXianguanjiaExpressName(),request.getXianguanjiaSenderAddressId());break;
                        case "SELF_PICKUP": lifecycle.confirmSelfPickup(orderId);break;
                        case "DELIVER": lifecycle.deliver(orderId);break;
                        case "RETURN": lifecycle.returnOrder(orderId,request.getReturnTrackingNo(),request.getReturnEstimateDays());break;
                        case "COMPLETE": lifecycle.complete(orderId,request.getHolderUserId());break;
                        case "INSPECTION": break;
                        default: throw invalid("操作无效");
                    }
                    RentalOrder updated=accessible(orders.findByIdForUpdate(orderId));
                    recordAudit(orderId,request);
                    if(journal.succeed(request.getRequestId(),updated.getStatus(),"操作已保存")!=1) throw new IllegalStateException("请求完成记录冲突");
                    return new ScanActionVO(request.getRequestId(),orderId,request.getAction(),"SUCCEEDED","操作已保存",updated.getStatus());
                });
            } catch (RuntimeException failure) {
                // Do not leak remote errors or erase the reservation. A failed UNKNOWN write leaves durable PROCESSING.
                tx().execute(status -> journal.markUnknown(request.getRequestId(),"结果待核对；请查询本请求并人工核实，勿新建请求重试"));
                reservation.record.setStatus("UNKNOWN");reservation.record.setMessage("结果待核对，请保留 requestId 并查询");
                return response(reservation.record);
            }
        }
    }

    public ScanActionVO read(Long orderId,String requestId) {
        // Reads remain available after the feature is switched off for controlled rollout/incident handling.
        requirePermission();requireUuid(requestId);RentalOrder order=accessible(orders.findById(orderId));
        ScanActionJournal record=journal.findByRequestId(requestId);
        if(record==null)return new ScanActionVO(requestId,orderId,null,"NOT_FOUND","尚未记录此请求；仅可用原 requestId 和相同内容重试",order.getStatus());
        if(!orderId.equals(record.getOrderId())) throw invalid("请求不存在或无权访问");
        return response(record);
    }

    private ScanActionVO saveRejected(Long orderId,ScanActionDTO request,String payload,String hash,String message) {
        ScanActionJournal rejected=newJournal(accessible(orders.findById(orderId)),request.getRequestId(),request.getAction(),payload,hash);
        rejected.setStatus("REJECTED");rejected.setMessage(message);
        try {tx().execute(s -> {if(journal.insert(rejected)!=1)throw new IllegalStateException("请求保存失败");return null;});}
        catch(DataIntegrityViolationException race) {
            ScanActionJournal existing=journal.findByRequestId(request.getRequestId());if(existing==null)throw race;return replay(existing,orderId,hash);
        }
        return response(rejected);
    }

    /** Existing closeout/standalone deposit APIs take the SAME durable exclusion before their remote phase. */
    public <T> T legacyOperation(Long orderId,Long holderUserId,boolean localCloseout,LegacyWork<T> work) throws Throwable {
        return legacyOperation(orderId,holderUserId,localCloseout,()->{},work);
    }

    public <T> T legacyOperation(Long orderId,Long holderUserId,boolean localCloseout,Runnable entryPreflight,LegacyWork<T> work) throws Throwable {
        return legacyReservedWork(orderId,localCloseout?"LEGACY_COMPLETE":"LEGACY_DEPOSIT_COMPLETE",
                Collections.singletonMap("holderUserId",holderUserId), () -> {
                    if(localCloseout)closeout.preflightComplete(orderId,holderUserId);else closeout.preflightDeposit(orderId);
                    entryPreflight.run();
                },work);
    }

    /** Standalone provider entry reserves durably; an existing legacy lifecycle transaction retains its row locks. */
    public <T> T legacyShipment(Long orderId,Map<String,Object> payload,Runnable preflight,LegacyWork<T> work) throws Throwable {
        if(TransactionSynchronizationManager.isActualTransactionActive()) {
            // Not a detached check-then-call: these locks live until the caller's transaction finishes.
            // Existing RentalOrderService.send/directShip already holds equipment->order before this entry.
            RentalOrder snapshot=accessible(orders.findById(orderId));
            equipment.findByIdForUpdate(snapshot.getEquipmentId());
            RentalOrder locked=accessible(orders.findByIdForUpdate(orderId));
            if(!Objects.equals(snapshot.getEquipmentId(),locked.getEquipmentId()))throw invalid("设备绑定已变化，请重新操作");
            if(journal.findActiveByOrderId(orderId)!=null)throw new ScanOperationBusyException("订单存在进行中或待核对操作");
            preflight.run();return work.run();
        }
        return legacyReservedWork(orderId,"LEGACY_SHIP",payload,preflight,work);
    }

    private <T> T legacyReservedWork(Long orderId,String action,Object requestPayload,Runnable preflight,LegacyWork<T> work) throws Throwable {
        outsideTransaction();
        String requestId=UUID.randomUUID().toString();
        ScanActionJournal reservation=tx().execute(s -> {
            RentalOrder snapshot=accessible(orders.findById(orderId));equipment.findByIdForUpdate(snapshot.getEquipmentId());
            RentalOrder order=accessible(orders.findByIdForUpdate(orderId));
            if(!Objects.equals(snapshot.getEquipmentId(),order.getEquipmentId()))throw invalid("设备绑定已变化，请重新操作");
            if(journal.findActiveByOrderId(orderId)!=null)throw new ScanOperationBusyException("订单存在进行中或待核对操作");
            preflight.run();
            String payload=write(requestPayload);
            ScanActionJournal fresh=newJournal(order,requestId,action,payload,sha256(payload));
            if(journal.insert(fresh)!=1)throw new IllegalStateException("结算占位保存失败");return fresh;
        });
        try(ScanMutationContext ignored=ScanMutationContext.enter(requestId,orderId)) {
            try {
                T result=work.run();
                tx().execute(s -> {
                    RentalOrder current=accessible(orders.findById(orderId));
                    if(journal.succeed(requestId,current.getStatus(),"旧接口操作已完成")!=1)throw new IllegalStateException("结算记录冲突");return null;
                });
                return result;
            } catch(Throwable failure) {
                try {tx().execute(s -> journal.markUnknown(requestId,"旧接口结果待核对，请查询 requestId="+requestId));}
                catch(RuntimeException persistenceFailure) {failure.addSuppressed(persistenceFailure);}
                if(Arrays.asList("COMPLETE","LEGACY_COMPLETE","LEGACY_DEPOSIT_COMPLETE").contains(action))
                    throw new ScanPendingReviewException(requestId,reservation.getCreatedAt(),orderId,action,failure);
                throw new IllegalStateException("操作结果待核对，请查询 requestId="+requestId);
            }
        }
    }
    @FunctionalInterface public interface LegacyWork<T> { T run() throws Throwable; }

    private void performRemote(Long id,ScanActionDTO r) {
        outsideTransaction();
        if("COMPLETE".equals(r.getAction())) closeout.closeLinkedDepositForScan(id,r.getHolderUserId());
        else if("SEND".equals(r.getAction()) || "SELF_PICKUP".equals(r.getAction())) {
            XianguanjiaOrder source=xgjOrders.findByRentalOrderId(id);
            if(source!=null) {
                boolean send="SEND".equals(r.getAction());
                xgj.shipForScan(source.getOrderNo(),send?r.getXianguanjiaExpressCode():null,send?r.getXianguanjiaExpressName():null,
                        send?r.getTrackingNoSend():null,send?r.getXianguanjiaSenderAddressId():null);
            }
        }
    }

    public void preflightRecoveredCompletion(RentalOrder o,Equipment e,ScanActionJournal record,Long holder) {
        ScanActionDTO original=readCompletionPayload(record);original.setHolderUserId(holder);
        preflight(o,e,original,true);
    }
    public void applyRecoveredCompletionEvidence(RentalOrder o,ScanActionJournal record,Long holder) {
        if(!ScanMutationContext.owns(record.getRequestId(),o.getId()))throw invalid("原请求尚未认领");
        ScanActionDTO original=readCompletionPayload(record);original.setHolderUserId(holder);applyEvidence(o,original);
    }
    private ScanActionDTO readCompletionPayload(ScanActionJournal record) {
        try {
            ScanActionDTO r=json.readValue(record.getPayloadJson(),ScanActionDTO.class);
            if(!"COMPLETE".equals(record.getAction()) || !"COMPLETE".equals(r.getAction())
                    || !Objects.equals(r.getRequestId(),record.getRequestId()))throw invalid("原完单核验内容不匹配");
            return r;
        }catch(java.io.IOException e){throw invalid("原完单核验内容格式异常");}
    }
    private void preflight(RentalOrder o,Equipment e,ScanActionDTO r) {preflight(o,e,r,false);}
    private void preflight(RentalOrder o,Equipment e,ScanActionDTO r,boolean recovery) {
        if (!Objects.equals(o.getEquipmentId(),r.getExpectedEquipmentId()) || !Objects.equals(o.getStatus(),r.getExpectedStatus())) throw invalid("设备绑定或订单状态已变化，请重新确认");
        if (e==null || Boolean.TRUE.equals(e.getDeleteStatus()) || !Objects.equals(e.getId(),o.getEquipmentId())) throw invalid("设备不存在");
        if (!"SN".equals(r.getVerificationCodeType()) && !"TOKEN".equals(r.getVerificationCodeType())) throw invalid("请扫描设备 SN 或二维码");
        requireText(r.getVerificationCode(),256,"设备核验码");
        if(!r.getVerificationCode().equals("SN".equals(r.getVerificationCodeType())?e.getSn():e.getQrToken())) throw invalid("实扫设备与订单不一致");
        check(Boolean.TRUE.equals(r.getDeviceChecked()),"请核对设备");
        if(direct(o)) throw invalid("直发订单请使用原订单页专用流程");
        validateEvidence(o,r);
        String action=r.getAction();
        if("SEND".equals(action) || "SELF_PICKUP".equals(action)) {
            check("CONFIRMED".equals(o.getStatus()),"仅已确认订单支持出库");
            check(EquipmentStatusRules.isAssignable(e.getStatus()),"设备当前状态不支持出库");
            check(Boolean.TRUE.equals(r.getAccessoriesChecked()) && Boolean.TRUE.equals(r.getRecipientChecked()),"请核对配件和收件人");
            if("SELF_PICKUP".equals(action)) {
                check("SELF".equals(o.getPickupMethod()),"仅自提订单支持此操作");
                check(!hasText(r.getTrackingNoSend()),"自提无需运单");
                nonNegative(o.getSendEstimateDays(),"自提时效");
            } else {
                check(!"SELF".equals(o.getPickupMethod()),"自提订单请使用确认自提");requireText(r.getTrackingNoSend(),100,"寄件单号");
                nonNegative(r.getSendEstimateDays(),"发货时效");
                BigDecimal cost=r.getSendCost()!=null?r.getSendCost():o.getSendCost();
                check(cost==null || (cost.signum()>=0 && cost.compareTo(new BigDecimal("20.00"))<=0),"寄件成本须为0至20元");
            }
            SfShipment shipment=sf.findActiveByOrderIdForUpdate(o.getId());
            if(shipment!=null) check("SEND".equals(action) && "CREATED".equals(shipment.getStatus())
                    && Objects.equals(shipment.getWaybillNo(),r.getTrackingNoSend()),"顺丰寄件尚待核对或运单不匹配，请先处理已有寄件");
            XianguanjiaOrder source=xgjOrders.findByRentalOrderId(o.getId());
            if(source!=null) {
                if("SEND".equals(action)) {requireText(r.getXianguanjiaExpressCode(),100,"闲管家快递编码");requireText(r.getXianguanjiaExpressName(),100,"闲管家快递名称");}
                boolean send="SEND".equals(action);
                xgj.preflightShipForScan(source.getOrderNo(),send?r.getXianguanjiaExpressCode():null,send?r.getXianguanjiaExpressName():null,
                        send?r.getTrackingNoSend():null,send?r.getXianguanjiaSenderAddressId():null);
            }
        } else if("DELIVER".equals(action)) check("SHIPPED".equals(o.getStatus()),"仅已发货订单支持确认送达");
        else if("RETURN".equals(action)) {check("DELIVERED".equals(o.getStatus()),"仅已送达订单支持确认归还");nonNegative(r.getReturnEstimateDays(),"退货时效");}
        else if("COMPLETE".equals(action)) {
            check("RETURNING".equals(o.getStatus()),"仅归还中订单支持验收完成");
            check(Boolean.TRUE.equals(r.getAccessoriesChecked()) && Boolean.TRUE.equals(r.getConditionOk()) && Boolean.TRUE.equals(r.getNoFurtherCharges()),"请完成配件、设备状况及无后续扣款确认");
            User holder=r.getHolderUserId()==null?null:users.findById(r.getHolderUserId());
            check(holder!=null && Boolean.TRUE.equals(holder.getStatus()) && !Boolean.TRUE.equals(holder.getDeleteStatus()),"请选择有效设备持有人");
            if(recovery)lifecycle.preflightComplete(o.getId(),r.getHolderUserId());
            else closeout.preflightComplete(o.getId(),r.getHolderUserId());
        } else if("INSPECTION".equals(action)) {
            check(Arrays.asList("SHIPPED","DELIVERED","RETURNING","SENT").contains(o.getStatus()),"当前状态不支持收货验机");
            requireText(r.getInspectionNote(),4000,"验机说明");
        }
    }

    private boolean direct(RentalOrder o) {
        if(o.getDirectShipToOrderId()!=null || o.getDirectShipAt()!=null) return true;
        List<EquipmentDirectShipPlan> related=plans.selectList(new LambdaQueryWrapper<EquipmentDirectShipPlan>()
                .eq(EquipmentDirectShipPlan::getDeleteStatus,false).in(EquipmentDirectShipPlan::getStatus,Arrays.asList("PLANNED","DRAFT","EXECUTED"))
                .and(q -> q.eq(EquipmentDirectShipPlan::getFromOrderId,o.getId()).or().eq(EquipmentDirectShipPlan::getToOrderId,o.getId())));
        if(!related.isEmpty())return true;
        // Legacy incoming link, including already completed source orders. Do not return these unscoped rows to the caller.
        return orders.selectCount(new LambdaQueryWrapper<RentalOrder>().eq(RentalOrder::getDeleteStatus,false)
                .eq(RentalOrder::getDirectShipToOrderId,o.getId()))>0;
    }

    private List<String> evidence(RentalOrder o,ScanActionDTO r) {
        LinkedHashSet<String> merged=new LinkedHashSet<>();
        if(hasText(o.getReceiveVoucher())) {
            try {
                JsonNode node=json.readTree(o.getReceiveVoucher());if(!node.isArray())throw invalid("历史收货凭证格式待核实，未覆盖");
                for(JsonNode value:node) {if(!value.isTextual())throw invalid("历史收货凭证格式待核实，未覆盖");merged.add(value.asText());}
            } catch (java.io.IOException ex) {throw invalid("历史收货凭证格式待核实，未覆盖");}
        }
        if(r.getEvidenceUrls()!=null)merged.addAll(r.getEvidenceUrls());
        return new ArrayList<>(merged);
    }
    private void validateEvidence(RentalOrder o,ScanActionDTO r) {
        if(r.getInspectionNote()!=null && r.getInspectionNote().length()>4000)throw invalid("验机说明过长");
        if(r.getEvidenceUrls()!=null) {
            check(r.getEvidenceUrls().size()<=30,"凭证数量过多");
            for(String url:r.getEvidenceUrls()) {
                requireText(url,2048,"凭证地址");
                check(url.startsWith("https://") || url.startsWith("http://") || (url.startsWith("/") && !url.startsWith("//")),"凭证地址格式无效");
            }
            if(!r.getEvidenceUrls().isEmpty())evidence(o,r);
        }
    }
    private void applyEvidence(RentalOrder o,ScanActionDTO r) {
        // Notes are immutable in journal.payload_json; preserve existing remark instead of repurposing it.
        if(r.getEvidenceUrls()!=null && !r.getEvidenceUrls().isEmpty()) {
            if(orders.update(null,new LambdaUpdateWrapper<RentalOrder>().eq(RentalOrder::getId,o.getId())
                    .set(RentalOrder::getReceiveVoucher,write(evidence(o,r))))!=1) throw new IllegalStateException("凭证保存失败");
        }
    }
    private void recordAudit(Long orderId,ScanActionDTO r) {
        Map<String,Object> detail=new LinkedHashMap<>();
        detail.put("orderId",orderId);detail.put("requestId",r.getRequestId());detail.put("action",r.getAction());
        detail.put("deviceChecked",r.getDeviceChecked());detail.put("accessoriesChecked",r.getAccessoriesChecked());
        detail.put("recipientChecked",r.getRecipientChecked());detail.put("conditionOk",r.getConditionOk());detail.put("noFurtherCharges",r.getNoFurtherCharges());
        detail.put("inspectionNote",r.getInspectionNote());detail.put("evidenceUrls",r.getEvidenceUrls());
        audit.record("租赁订单","INSPECTION".equals(r.getAction())?"扫码验机":"扫码操作","订单 ID "+orderId,write(detail));
    }
    private ScanActionJournal newJournal(RentalOrder order,String id,String action,String payload,String hash) {
        ScanActionJournal j=new ScanActionJournal();j.setRequestId(id);j.setOrderId(order.getId());j.setEquipmentId(order.getEquipmentId());
        j.setActorId(SecurityUtils.getCurrentUserId());j.setAction(action);j.setPayloadJson(payload);j.setPayloadHash(hash);
        j.setStatus("PROCESSING");j.setMessage("正在处理，请保留 requestId");j.setOrderStatus(order.getStatus());j.setCreatedAt(LocalDateTime.now());return j;
    }
    private ScanActionVO replay(ScanActionJournal j,Long orderId,String hash) {
        if(!orderId.equals(j.getOrderId()) || !hash.equals(j.getPayloadHash()))throw invalid("requestId 已用于不同请求内容");return response(j);
    }
    private ScanActionVO response(ScanActionJournal j) {
        String state=j.getStatus();
        ScanActionVO response=new ScanActionVO(j.getRequestId(),j.getOrderId(),j.getAction(),state,j.getMessage(),j.getOrderStatus());
        if("UNKNOWN".equals(state) || "PROCESSING".equals(state)) {
            response.setReasonCode("ORDER_ACTION_PENDING_REVIEW");response.setBlockedRequestId(j.getRequestId());
            response.setOccurredAt(j.getCreatedAt()==null?null:j.getCreatedAt().toString());
        }
        if("REJECTED".equals(state) && j.getMessage()!=null) {
            java.util.regex.Matcher match=java.util.regex.Pattern.compile("requestId=([0-9a-f-]{36})").matcher(j.getMessage());
            if(match.find()) {
                ScanActionJournal blocked=journal.findByRequestId(match.group(1));
                RentalOrder blocking=blocked==null?null:orders.findById(blocked.getOrderId());
                if(blocked!=null && blocking!=null && DataScope.canViewOrder(blocking)
                        && SecurityUtils.hasPermission("rental-order:query")) {
                    response.setReasonCode("ORDER_ACTION_PENDING_REVIEW");response.setBlockedRequestId(blocked.getRequestId());
                    response.setRecoveryOrderId(blocked.getOrderId());response.setRecoveryAction(blocked.getAction());
                    response.setOccurredAt(blocked.getCreatedAt()==null?null:blocked.getCreatedAt().toString());
                }
            }
        }
        return response;
    }
    private void checkRequest(ScanActionDTO r) {
        check(r!=null,"请求内容为空");requireUuid(r.getRequestId());check(ACTIONS.contains(r.getAction()),"操作无效");
        check(r.getExpectedEquipmentId()!=null && r.getExpectedStatus()!=null,"缺少设备和状态核对值");
        if(r.getReturnTrackingNo()!=null && r.getReturnTrackingNo().length()>100)throw invalid("退货单号过长");
    }
    private static void requireUuid(String value) {
        try {if(value==null || !UUID.fromString(value).toString().equals(value))throw invalid("requestId 必须为规范 UUID");}
        catch(RuntimeException ex) {throw invalid("requestId 必须为规范 UUID");}
    }
    private RentalOrder accessible(RentalOrder o) {if(o==null || Boolean.TRUE.equals(o.getDeleteStatus()) || !DataScope.canViewOrder(o))throw invalid("订单不存在或无权访问");return o;}
    private void enabled() {requirePermission();if(!properties.isEnabledFor(SecurityUtils.getCurrentUserId()))throw new IllegalStateException("扫码工作台未对当前用户启用");}
    private static void requireScanPermissions() {
        requirePermission();
        if(!SecurityUtils.hasPermission("rental-order:query") || !SecurityUtils.hasPermission("equipment:query"))throw invalid("缺少订单或设备查询权限");
    }
    private static void requirePermission() {if(SecurityUtils.getCurrentUserId()==null || !SecurityUtils.hasPermission("rental-order:update"))throw invalid("缺少租赁订单更新权限");}
    private static void outsideTransaction() {if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("扫码远程阶段应在数据库事务外执行");}
    private TransactionTemplate tx() {TransactionTemplate t=new TransactionTemplate(transactionManager);t.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);t.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);return t;}
    private String write(Object value) {try{return json.writeValueAsString(value);}catch(Exception ex){throw new IllegalStateException("请求序列化失败",ex);}}
    private static String sha256(String value) {try{byte[] digest=MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));StringBuilder s=new StringBuilder();for(byte b:digest)s.append(String.format("%02x",b));return s.toString();}catch(Exception ex){throw new IllegalStateException(ex);}}
    private static boolean hasText(String value) {return value!=null && !value.trim().isEmpty();}
    private static void requireText(String value,int max,String name) {check(hasText(value) && value.length()<=max && value.equals(value.trim()),name+"为空、过长或含首尾空白");}
    private static void nonNegative(Integer n,String name) {check(n==null || n>=0,name+"应大于等于0");}
    private static void check(boolean ok,String message) {if(!ok)throw invalid(message);}
    private static IllegalArgumentException invalid(String message) {return new IllegalArgumentException(message);}
    private static final class Reservation {final ScanActionJournal record;final boolean created;Reservation(ScanActionJournal r,boolean c){record=r;created=c;}}
}
