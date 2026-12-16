package com.dji.service.benefit;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.dji.entity.*;
import com.dji.repository.*;
import com.dji.service.*;
import com.dji.common.dto.*;
import com.dji.security.DataScope;
import com.dji.security.SecurityUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.util.StringUtils;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/** Canonical benefit ledger. All order monetary columns below are server-owned mirrors. */
@Service @RequiredArgsConstructor
public class RentalBenefitService {
    private final RentalOrderBenefitRepository benefits;
    private final XianyuSellerOrderRepository sources;
    private final XianyuSellerAccountRepository accounts;
    private final PlatformMerchantRepository merchants;
    private final RentalOrderRepository orders;
    private final EquipmentRepository equipment;
    private final AuditLogService audit;
    private final OrderProfitCalculator profits;
    private final ObjectMapper json = new ObjectMapper();
    @org.springframework.beans.factory.annotation.Value("${dji.benefit.write-enabled:${DJI_BENEFIT_WRITE_ENABLED:false}}")
    private boolean writeEnabled;
    private void requireWrites(){if(!writeEnabled)throw new IllegalStateException("权益当前为只读预览，核对商品及候选后由管理员开启关联与核验");}

    public boolean isBenefit(XianyuSellerOrder source) {
        return source!=null && ("BENEFIT".equals(source.getBusinessType())
                || BenefitPolicy.configured(source.getAccountId()==null?null:accounts.selectById(source.getAccountId()),source.getItemId()));
    }

    /** Called after equipment lock acquisition in every main-rental creation path. */
    public void rejectMainOrderUse(String orderNo) {
        if(!StringUtils.hasText(orderNo)) return;
        XianyuSellerOrder source=sources.lockByOrderNo(orderNo);
        if(isBenefit(source) || (source!=null && benefits.findBySource(source.getId())!=null))
            throw new IllegalArgumentException("随心换权益订单只用于关联权益，不作为主租赁订单转入");
    }

    public void requireSourceAccess(XianyuSellerOrder source) {
        requirePermission("xianyu:seller:list");
        XianyuSellerAccount account=source==null?null:accounts.selectById(source.getAccountId());
        PlatformMerchant merchant=account==null?null:merchants.selectById(account.getPlatformMerchantId());
        if(account==null || Boolean.TRUE.equals(account.getDeleteStatus()) || merchant==null
                || Boolean.TRUE.equals(merchant.getDeleteStatus())) throw new IllegalArgumentException("来源店铺已失效");
        if(!SecurityUtils.isAdmin() && !Objects.equals(merchant.getOwnerUserId(),SecurityUtils.getCurrentUserId()))
            throw new SecurityException("无权限访问该店铺权益订单");
    }
    private static void requirePermission(String permission) {
        if(SecurityUtils.getCurrentUserId()==null || !(SecurityUtils.isAdmin()||SecurityUtils.hasPermission(permission)))
            throw new SecurityException("缺少操作权限");
    }
    private static void requireOrderAccess(RentalOrder order,boolean creating) {
        requirePermission(creating?"rental-order:create":"rental-order:update");
        if(order==null || (!creating && !DataScope.canViewOrder(order))) throw new SecurityException("无权限修改该租赁订单");
        if(("COMPLETED".equals(order.getStatus()) || Boolean.TRUE.equals(order.getDeleteStatus())) && !SecurityUtils.isAdmin())
            throw new IllegalStateException("已完结订单仅管理员可编辑权益");
    }

    /** Caller already holds equipment -> rental locks; joint creation participates in same transaction. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void saveSelection(RentalOrder order,BenefitSelectionDTO selection,boolean creating) {
        if(selection==null) return;
        requireWrites();
        requireOrderAccess(order,creating);
        if(selection.getEnabled()==null) throw new IllegalArgumentException("请选择是否购买随心换权益");
        RentalOrderBenefit current=benefits.lockRental(order.getId());
        boolean enabled=Boolean.TRUE.equals(selection.getEnabled());
        boolean changed=current!=null && (!enabled || !Objects.equals(current.getSourceSnapshotId(),selection.getSourceSnapshotId()));
        if(changed && !Boolean.TRUE.equals(selection.getConfirmed())) throw new IllegalArgumentException("请确认更换或解除权益关联");
        if(!enabled) {
            if(current!=null) { detach(current,order); mirror(order,null); }
            return;
        }
        if(Boolean.TRUE.equals(order.getDeleteStatus()) || "CANCELLED".equals(order.getStatus()))
            throw new IllegalArgumentException("取消或删除的租赁订单不新增权益关联");
        if(selection.getSourceSnapshotId()==null) throw new IllegalArgumentException("请选择随心换权益订单");
        XianyuSellerOrder source=sources.lockById(selection.getSourceSnapshotId());
        requireSourceAccess(source);
        if(isBenefit(source)) source.setBusinessType("BENEFIT");
        // An unchanged link remains editable even if its source now needs refund review.
        if(current!=null && Objects.equals(current.getSourceSnapshotId(),source.getId())) {
            refreshReview(current,source,order); mirror(order,current); return;
        }
        String reason=BenefitPolicy.ineligibleReason(source);
        if(reason!=null) throw new IllegalArgumentException(reason);
        if(Objects.equals(order.getOrderNo(),source.getOrderId()) || orders.findByOrderNo(source.getOrderId())!=null)
            throw new IllegalArgumentException("权益单号已用作主租赁订单，需人工核对");
        XianyuSellerAccount account=accounts.selectById(source.getAccountId());
        if(!Boolean.TRUE.equals(account.getEnabled())) throw new IllegalArgumentException("来源卖家账号已停用");
        PlatformMerchant merchant=merchants.selectById(account.getPlatformMerchantId());
        if(merchant.getFeeRate()==null || merchant.getFeeRate().signum()<0 || merchant.getFeeRate().compareTo(BigDecimal.ONE)>0
                || merchant.getOwnerUserId()==null) throw new IllegalArgumentException("请先补齐权益店铺费率和费用归属");
        RentalOrderBenefit next=benefits.lockSource(source.getId());
        if(next!=null && next.getRentalOrderId()!=null && !Objects.equals(next.getRentalOrderId(),order.getId()))
            throw new IllegalStateException("该权益订单已关联其他租赁订单，请刷新");
        if(next==null) { next=newRecord(source); benefits.insert(next); }
        if(money(next.getRefundAmount()).signum()>0) throw new IllegalStateException("已核验退款的权益订单不重新关联");
        if("PENDING".equals(next.getReviewStatus())) throw new IllegalStateException("该权益订单待人工核验，暂不关联");
        // Preserve the original fee/ownership snapshot when correcting a previous association.
        if(next.getPlatformFeeRate()==null) {
            next.setPlatformMerchantId(merchant.getId()); next.setPlatformFeeRate(merchant.getFeeRate());
            next.setPlatformFee(money(source.getAmount()).multiply(merchant.getFeeRate()).setScale(3,RoundingMode.HALF_UP));
            next.setIncomeUserId(merchant.getOwnerUserId()); next.setFeeUserId(merchant.getOwnerUserId());
        }
        if(changed) detach(current,order);
        next.setRentalOrderId(order.getId()); next.setLastRentalOrderId(order.getId()); bump(next);
        benefits.updateById(next);
        sources.update(null,new LambdaUpdateWrapper<XianyuSellerOrder>().eq(XianyuSellerOrder::getId,source.getId()).set(XianyuSellerOrder::getBusinessType,"BENEFIT"));
        mirror(order,next); log("关联",next,Collections.singletonMap("rentalOrderId",order.getId()));
    }

    private RentalOrderBenefit newRecord(XianyuSellerOrder source) {
        RentalOrderBenefit record=new RentalOrderBenefit(); record.setSourceSnapshotId(source.getId());
        record.setSourceOrderNo(source.getOrderId());record.setAccountId(source.getAccountId());record.setItemId(source.getItemId());
        record.setAmount(money(source.getAmount())); record.setRefundAmount(money(null)); record.setFeeRefundAmount(money(null));
        snapshotFee(record, source);
        record.setReviewStatus("CLEAR");record.setVersion(0L);record.setSourceFingerprint(fingerprint(source));record.setDeleteStatus(false);
        return record;
    }
    private void snapshotFee(RentalOrderBenefit b,XianyuSellerOrder source) {
        if(b.getPlatformFeeRate()!=null) return;
        XianyuSellerAccount a=source.getAccountId()==null?null:accounts.selectById(source.getAccountId());
        PlatformMerchant m=a==null?null:merchants.selectById(a.getPlatformMerchantId());
        if(m==null || Boolean.TRUE.equals(m.getDeleteStatus()) || m.getOwnerUserId()==null || m.getFeeRate()==null
                || m.getFeeRate().signum()<0 || m.getFeeRate().compareTo(BigDecimal.ONE)>0) return;
        b.setPlatformMerchantId(m.getId()); b.setPlatformFeeRate(m.getFeeRate());
        b.setPlatformFee(money(source.getAmount()).multiply(m.getFeeRate()).setScale(3,RoundingMode.HALF_UP));
        b.setIncomeUserId(m.getOwnerUserId());b.setFeeUserId(m.getOwnerUserId());
    }
    private void detach(RentalOrderBenefit record,RentalOrder order) {
        record.setLastRentalOrderId(order.getId());record.setRentalOrderId(null);bump(record);
        benefits.update(null,new LambdaUpdateWrapper<RentalOrderBenefit>().eq(RentalOrderBenefit::getId,record.getId())
                .set(RentalOrderBenefit::getRentalOrderId,null).set(RentalOrderBenefit::getLastRentalOrderId,order.getId())
                .set(RentalOrderBenefit::getVersion,record.getVersion()));
        log("解除关联",record,Collections.singletonMap("rentalOrderId",order.getId()));
    }

    /** Sync only creates/updates the ledger; never silently binds or recognizes income. */
    @Transactional
    public void observe(Long sourceId) {
        XianyuSellerOrder snapshot=sources.selectById(sourceId);
        if(!isBenefit(snapshot)) return;
        RentalOrderBenefit prior=benefits.findBySource(sourceId);
        RentalOrder order=prior==null || prior.getRentalOrderId()==null?null:lockOrder(prior.getRentalOrderId());
        XianyuSellerOrder source=sources.lockById(sourceId);
        if(!isBenefit(source)) return;
        source.setBusinessType("BENEFIT");
        RentalOrderBenefit record=benefits.lockSource(sourceId);
        if(record==null) {record=newRecord(source);benefits.insert(record);}
        if(record.getRentalOrderId()!=null && (order==null || !Objects.equals(record.getRentalOrderId(),order.getId())))
            throw new IllegalStateException("权益关联已变化，请重试同步");
        refreshReview(record,source,order);
        if(order!=null && !Boolean.TRUE.equals(order.getDeleteStatus())) mirror(order,record);
    }
    private void refreshReview(RentalOrderBenefit record,XianyuSellerOrder source,RentalOrder order) {
        String fingerprint=fingerprint(source,order);
        String reason=BenefitPolicy.ineligibleReason(source);
        if(order!=null && (Boolean.TRUE.equals(order.getDeleteStatus()) || "CANCELLED".equals(order.getStatus())))
            reason="主租赁订单取消或删除，请核验权益款项";
        if(!Objects.equals(record.getAccountId(),source.getAccountId()) || !Objects.equals(record.getItemId(),source.getItemId()))
            reason="权益来源账号或商品身份变化";
        boolean paymentHoldResolved=reason==null && record.getRentalOrderId()==null && "PENDING".equals(record.getReviewStatus())
                && ("权益订单尚未付款".equals(record.getReviewReason()) || "缺少明确付款时间，请先刷新来源详情".equals(record.getReviewReason()));
        boolean pending=reason!=null && !fingerprint.equals(record.getReviewedFingerprint());
        boolean changed=!Objects.equals(record.getSourceFingerprint(),fingerprint)
                || paymentHoldResolved || (pending && (!"PENDING".equals(record.getReviewStatus())||!Objects.equals(reason,record.getReviewReason())));
        if(!changed) return;
        record.setSourceFingerprint(fingerprint);
        if(pending) {record.setReviewStatus("PENDING");record.setReviewReason(reason);}
        if(paymentHoldResolved) {record.setReviewStatus("CLEAR");record.setReviewReason(null);}
        bump(record);benefits.updateById(record);
        if(paymentHoldResolved) benefits.update(null,new LambdaUpdateWrapper<RentalOrderBenefit>().eq(RentalOrderBenefit::getId,record.getId()).set(RentalOrderBenefit::getReviewReason,null));
    }
    private RentalOrder lockOrder(Long id) {
        RentalOrder snapshot=orders.findById(id);
        if(snapshot==null) snapshot=orders.findAnyByIdForBenefit(id);
        if(snapshot==null) return null;
        if(snapshot.getEquipmentId()!=null && snapshot.getEquipmentId()>0) equipment.findByIdForUpdate(snapshot.getEquipmentId());
        RentalOrder locked=Boolean.TRUE.equals(snapshot.getDeleteStatus())?orders.lockAnyByIdForBenefit(id):orders.findByIdForUpdate(id);
        if(locked!=null && !Objects.equals(locked.getEquipmentId(),snapshot.getEquipmentId()))
            throw new IllegalStateException("订单设备已变化，请重试");
        return locked;
    }
    @Transactional
    public RentalOrderBenefit reconcile(Long id,BenefitReconcileDTO request) {
        requireWrites();
        RentalOrderBenefit snapshot=benefits.selectById(id);
        if(snapshot==null) throw new IllegalArgumentException("权益记录不存在");
        Long rentalId=snapshot.getRentalOrderId()!=null?snapshot.getRentalOrderId():snapshot.getLastRentalOrderId();
        RentalOrder order=rentalId==null?null:lockOrder(rentalId);
        if(order!=null) requireOrderAccess(order,false);
        else if(!SecurityUtils.isAdmin()) throw new SecurityException("未关联或已删除订单的权益仅管理员核验");
        requirePermission("rental-order:update");
        XianyuSellerOrder source=sources.lockById(snapshot.getSourceSnapshotId());requireSourceAccess(source);
        RentalOrderBenefit record=benefits.lockId(id);
        if(!Objects.equals(record.getRentalOrderId(),snapshot.getRentalOrderId())) throw new IllegalStateException("权益关联已变化，请刷新");
        if(request==null || request.getExpectedVersion()==null || !StringUtils.hasText(request.getNote()) || request.getNote().trim().length()>500)
            throw new IllegalArgumentException("请填写核验依据并刷新记录版本");
        BigDecimal refund=checkedMoney(request.getRefundAmount(),record.getAmount(),"退款金额");
        if(record.getPlatformFee()==null) snapshotFee(record,source);
        if(record.getPlatformFee()==null) {
            // Unbound source fee is still unknown; do not fabricate a zero-cost refund record.
            throw new IllegalArgumentException("权益手续费快照未确认，请先核对店铺费率及历史关联");
        }
        BigDecimal feeRefund=checkedMoney(request.getFeeRefundAmount(),record.getPlatformFee(),"手续费退回");
        String fp=fingerprint(source,order);
        if(!Objects.equals(record.getVersion(),request.getExpectedVersion())) {
            if(money(record.getRefundAmount()).compareTo(refund)==0 && money(record.getFeeRefundAmount()).compareTo(feeRefund)==0
                    && request.getNote().trim().equals(record.getReconciliationNote()) && fp.equals(record.getReviewedFingerprint())) return record;
            throw new IllegalStateException("权益状态已变化，请刷新后核验");
        }
        if(!Objects.equals(record.getSourceFingerprint(),fp)) throw new IllegalStateException("来源订单已变化，请同步并刷新后核验");
        Map<String,Object> before=new LinkedHashMap<>();before.put("refund",record.getRefundAmount());before.put("feeRefund",record.getFeeRefundAmount());
        record.setRefundAmount(refund);record.setFeeRefundAmount(feeRefund);record.setReconciliationNote(request.getNote().trim());
        record.setReviewStatus("CONFIRMED");record.setReviewedFingerprint(fp);record.setReviewedBy(SecurityUtils.getCurrentUserId());record.setReviewedAt(LocalDateTime.now());
        bump(record);benefits.updateById(record);
        if(order!=null && record.getRentalOrderId()!=null && !Boolean.TRUE.equals(order.getDeleteStatus())) mirror(order,record);
        before.put("afterRefund",refund);before.put("afterFeeRefund",feeRefund);before.put("note",request.getNote().trim());log("退款核验",record,before);return record;
    }
    private BigDecimal checkedMoney(BigDecimal value,BigDecimal max,String name) {
        if(value==null || value.signum()<0 || value.compareTo(money(max))>0 || value.stripTrailingZeros().scale()>3)
            throw new IllegalArgumentException(name+"应在0与原金额之间，最多三位小数");
        return money(value);
    }

    /** Called while rental locks are already held; no automatic refund or unlink. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void markOrderClosed(RentalOrder order) {
        RentalOrderBenefit record=benefits.lockRental(order.getId());if(record==null) return;
        if(!"PENDING".equals(record.getReviewStatus())) {
            record.setReviewStatus("PENDING");record.setReviewReason("主租赁订单取消或删除，请核验权益款项");
            XianyuSellerOrder source=sources.selectById(record.getSourceSnapshotId());
            if(source!=null) record.setSourceFingerprint(fingerprint(source,order));
            bump(record);benefits.updateById(record);
            mirror(order,record);log("主单关闭待核验",record,Collections.singletonMap("rentalOrderId",order.getId()));
        }
    }
    private void mirror(RentalOrder order,RentalOrderBenefit record) {
        order.setBenefitRecordId(record==null?null:record.getId());order.setBenefitOrderNo(record==null?null:record.getSourceOrderNo());
        order.setBenefitIncome(record==null?money(null):money(record.getAmount()).subtract(money(record.getRefundAmount())));
        order.setBenefitPlatformFee(record==null?money(null):money(record.getPlatformFee()).subtract(money(record.getFeeRefundAmount())));
        order.setBenefitReviewStatus(record==null?null:record.getReviewStatus());
        order.setBenefitIncomeUserId(record==null?null:record.getIncomeUserId());order.setBenefitFeeUserId(record==null?null:record.getFeeUserId());
        profits.fill(order);
        orders.update(null,new LambdaUpdateWrapper<RentalOrder>().eq(RentalOrder::getId,order.getId())
                .set(RentalOrder::getBenefitRecordId,order.getBenefitRecordId()).set(RentalOrder::getBenefitOrderNo,order.getBenefitOrderNo())
                .set(RentalOrder::getBenefitIncome,order.getBenefitIncome()).set(RentalOrder::getBenefitPlatformFee,order.getBenefitPlatformFee())
                .set(RentalOrder::getBenefitReviewStatus,order.getBenefitReviewStatus()).set(RentalOrder::getBenefitIncomeUserId,order.getBenefitIncomeUserId())
                .set(RentalOrder::getBenefitFeeUserId,order.getBenefitFeeUserId()).set(RentalOrder::getOrderProfit,order.getOrderProfit()));
    }
    public Map<String,Object> detail(Long id) {
        RentalOrderBenefit record=benefits.selectById(id);if(record==null) throw new IllegalArgumentException("权益记录不存在");
        Long orderId=record.getRentalOrderId()!=null?record.getRentalOrderId():record.getLastRentalOrderId();
        RentalOrder order=orderId==null?null:orders.findById(orderId);
        if(order==null && orderId!=null) order=orders.findAnyByIdForBenefit(orderId);
        if(order==null) { requireSourceAccess(sources.selectById(record.getSourceSnapshotId())); }
        else {requirePermission("rental-order:query");if(!DataScope.canViewOrder(order)) throw new SecurityException("无权限查看该租赁订单");}
        Map<String,Object> out=new LinkedHashMap<>();out.put("record",record);out.put("rentalOrderNo",order==null?null:order.getOrderNo());
        boolean sourceAccess;try{requireSourceAccess(sources.selectById(record.getSourceSnapshotId()));sourceAccess=true;}catch(SecurityException|IllegalArgumentException e){sourceAccess=false;}
        out.put("canReconcile",writeEnabled && sourceAccess && canReconcile(order));out.put("writeEnabled",writeEnabled);
        return out;
    }
    private boolean canReconcile(RentalOrder order) {
        return (SecurityUtils.isAdmin()||SecurityUtils.hasPermission("rental-order:update"))
                && (SecurityUtils.isAdmin()||SecurityUtils.hasPermission("xianyu:seller:list"))
                && (order!=null?DataScope.canViewOrder(order)&&(!"COMPLETED".equals(order.getStatus())||SecurityUtils.isAdmin()):SecurityUtils.isAdmin());
    }
    public Map<String,Object> options(Long rentalOrderId,String mainOrderNo,String buyerNick,String keyword) {
        requirePermission("xianyu:seller:list");
        requirePermission(rentalOrderId==null?"rental-order:create":"rental-order:update");
        RentalOrder rental=rentalOrderId==null?null:orders.findById(rentalOrderId);
        if(rentalOrderId!=null) {requireOrderAccess(rental,false);mainOrderNo=rental.getOrderNo();buyerNick=StringUtils.hasText(rental.getXianyuBuyerNick())?rental.getXianyuBuyerNick():rental.getUserNickname();}
        List<Long> allowedAccounts=allowedAccountIds();
        Map<String,Object> out=new LinkedHashMap<>();out.put("writeEnabled",writeEnabled);out.put("items",Collections.emptyList());
        if(allowedAccounts.isEmpty()) return out;
        XianyuSellerOrder main=StringUtils.hasText(mainOrderNo)?sources.selectOne(new LambdaQueryWrapper<XianyuSellerOrder>()
                .eq(XianyuSellerOrder::getOrderId,mainOrderNo).in(XianyuSellerOrder::getAccountId,allowedAccounts).last("LIMIT 1")):null;
        String buyerId=main==null?null:main.getBuyerId();final String nick=StringUtils.hasText(buyerNick)?buyerNick.trim():main==null?null:main.getBuyerNick();
        List<XianyuSellerOrder> candidates=sources.selectList(new LambdaQueryWrapper<XianyuSellerOrder>()
                .in(XianyuSellerOrder::getAccountId,allowedAccounts).eq(StringUtils.hasText(keyword),XianyuSellerOrder::getOrderId,keyword==null?null:keyword.trim())
                .orderByDesc(XianyuSellerOrder::getOrderCreateTime));
        Map<Long,RentalOrderBenefit> records=benefits.selectList(new LambdaQueryWrapper<RentalOrderBenefit>()
                .in(RentalOrderBenefit::getAccountId,allowedAccounts)).stream().collect(Collectors.toMap(RentalOrderBenefit::getSourceSnapshotId,b->b));
        List<Map<String,Object>> rows=new ArrayList<>();
        for(XianyuSellerOrder s:candidates) {
            if(!isBenefit(s)) continue;s.setBusinessType("BENEFIT");
            if(BenefitPolicy.ineligibleReason(s)!=null) continue;
            RentalOrderBenefit b=records.get(s.getId());
            if(b!=null && ((b.getRentalOrderId()!=null && !Objects.equals(b.getRentalOrderId(),rentalOrderId))||"PENDING".equals(b.getReviewStatus())||money(b.getRefundAmount()).signum()>0)) continue;
            if(orders.findByOrderNo(s.getOrderId())!=null) continue;
            Map<String,Object> row=sourceView(s,b);
            int rank=StringUtils.hasText(buyerId)&&buyerId.equals(s.getBuyerId())?0:StringUtils.hasText(nick)&&nick.equals(s.getBuyerNick())?1:2;
            row.put("matchRank",rank);row.put("matchReason",rank==0?"同买家ID":rank==1?"同买家昵称":"其他权益单，请核对买家");rows.add(row);
        }
        rows.sort(Comparator.comparingInt(r->(Integer)r.get("matchRank")));
        out.put("items",rows.subList(0,Math.min(rows.size(),100)));out.put("total",rows.size());return out;
    }
    public Map<String,Object> summary() {
        requirePermission("xianyu:seller:list"); List<Long> ids=visibleAccountIds(false);Map<String,Object> out=new LinkedHashMap<>();
        long pending=0,unbound=0,conflicts=0;BigDecimal total=money(null),pendingAmount=money(null);
        if(!ids.isEmpty()) for(RentalOrderBenefit b:benefits.selectList(new LambdaQueryWrapper<RentalOrderBenefit>().in(RentalOrderBenefit::getAccountId,ids))) {
            XianyuSellerOrder s=sources.selectById(b.getSourceSnapshotId());
            if("PENDING".equals(b.getReviewStatus())){pending++;pendingAmount=pendingAmount.add(money(b.getAmount()).subtract(money(b.getRefundAmount())));}
            if(s!=null && s.getRentalOrderId()!=null) conflicts++;
            if(b.getRentalOrderId()==null && s!=null && BenefitPolicy.ineligibleReason(s)==null){unbound++;total=total.add(money(b.getAmount()).subtract(money(b.getRefundAmount())));}
        }
        out.put("unboundCount",unbound);out.put("unboundAmount",total);out.put("pendingCount",pending);out.put("pendingAmount",pendingAmount);out.put("conflictCount",conflicts);return out;
    }
    public void annotate(List<XianyuSellerOrder> rows) {
        if(rows==null||rows.isEmpty())return;
        List<Long> ids=rows.stream().map(XianyuSellerOrder::getId).collect(Collectors.toList());
        Map<Long,RentalOrderBenefit> bySource=benefits.selectList(new LambdaQueryWrapper<RentalOrderBenefit>().in(RentalOrderBenefit::getSourceSnapshotId,ids))
                .stream().collect(Collectors.toMap(RentalOrderBenefit::getSourceSnapshotId,b->b));
        for(XianyuSellerOrder s:rows){RentalOrderBenefit b=bySource.get(s.getId());if(b==null)continue;
            s.setBenefitRecordId(b.getId());s.setBenefitRentalOrderId(b.getRentalOrderId());s.setBenefitReviewStatus(b.getReviewStatus());
        }
    }
    private List<Long> allowedAccountIds() { return visibleAccountIds(true); }
    private List<Long> visibleAccountIds(boolean enabledOnly) {
        List<Long> ids=new ArrayList<>();
        for(XianyuSellerAccount a:accounts.selectList(new LambdaQueryWrapper<XianyuSellerAccount>().eq(enabledOnly,XianyuSellerAccount::getEnabled,true))) {
            PlatformMerchant m=merchants.selectById(a.getPlatformMerchantId());
            if(m!=null && !Boolean.TRUE.equals(m.getDeleteStatus())&&(SecurityUtils.isAdmin()||Objects.equals(m.getOwnerUserId(),SecurityUtils.getCurrentUserId())))ids.add(a.getId());
        }return ids;
    }
    private Map<String,Object> sourceView(XianyuSellerOrder s,RentalOrderBenefit b) {
        Map<String,Object> r=new LinkedHashMap<>();r.put("sourceSnapshotId",String.valueOf(s.getId()));r.put("orderNo",s.getOrderId());
        r.put("buyerNick",s.getBuyerNick());r.put("shopName",s.getAccountName());r.put("title",s.getTitle());r.put("amount",s.getAmount());r.put("paidAt",s.getOrderPaidTime());
        r.put("benefitId",b==null?null:String.valueOf(b.getId()));return r;
    }
    private static BigDecimal money(BigDecimal v){return (v==null?BigDecimal.ZERO:v).setScale(3,RoundingMode.HALF_UP);}
    private static void bump(RentalOrderBenefit b){b.setVersion(b.getVersion()==null?1L:b.getVersion()+1);}
    private String fingerprint(XianyuSellerOrder source,RentalOrder order) {
        String value=fingerprint(source);
        if(order!=null && (Boolean.TRUE.equals(order.getDeleteStatus())||"CANCELLED".equals(order.getStatus())))
            value=org.apache.commons.codec.digest.DigestUtils.sha256Hex(value+"|"+order.getId()+"|"+order.getStatus()+"|"+order.getDeleteStatus());
        return value;
    }
    private String fingerprint(XianyuSellerOrder s){
        String value=Arrays.asList(s.getAccountId(),s.getItemId(),s.getOrderStatus(),s.getOrderPaidTime(),s.getQuantity(),s.getAmount()==null?null:s.getAmount().stripTrailingZeros().toPlainString(),s.getRentalOrderId()).toString();
        return org.apache.commons.codec.digest.DigestUtils.sha256Hex(value);
    }
    private void log(String action,RentalOrderBenefit record,Map<String,?> details){
        Map<String,Object> data=new LinkedHashMap<>(details);data.put("benefitId",record.getId());data.put("sourceOrderNo",record.getSourceOrderNo());data.put("version",record.getVersion());
        try{audit.record("随心换权益",action,record.getSourceOrderNo(),json.writeValueAsString(data));}
        catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException("权益审计序列化失败",e);}
    }
}
