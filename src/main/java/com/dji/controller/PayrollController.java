package com.dji.controller;
import com.dji.common.*;
import com.dji.common.dto.PayrollDTO;
import com.dji.service.PayrollService;
import org.springframework.web.bind.annotation.*;
import lombok.RequiredArgsConstructor;
@RestController @RequestMapping("/api/payroll") @RequiredArgsConstructor public class PayrollController    {
    private final PayrollService service;
    @org.springframework.beans.factory.annotation.Autowired private com.dji.service.PayrollCommissionService commission;
    @GetMapping("/users") @RequiresAnyPermission({"payroll:update","payroll:pay"}) public Result<?> users() {
        return Result.ok(service.userSelector());
    }
    private Result<?> mutation(java.util.Map<String,Object> detail) {
        if (com.dji.security.SecurityUtils.hasPermission("payroll:view")) return Result.ok(detail);
        java.util.Map<String,Object> ack=new java.util.LinkedHashMap<>();
        ack.put("id",detail.get("id"));ack.put("revision",detail.get("revision"));ack.put("status",detail.get("status"));
        return Result.ok(ack);
    }
    @GetMapping("/page") @RequiresPermission("payroll:view") public Result<?> page(@RequestParam(defaultValue="1") int current,@RequestParam(defaultValue="10") int size,@RequestParam(required=false) String month)   {
        return Result.ok(service.page(current,size,month));
    }
    @GetMapping("/month") @RequiresPermission("payroll:view") public Result<?> month(@RequestParam String month)   {
        return Result.ok(service.month(month));
    }
    @PutMapping("/month") @RequiresPermission("payroll:update") public Result<?> save(@RequestBody PayrollDTO d)   {
        return mutation(service.save(d));
    }
    @GetMapping("/{id}") @RequiresPermission("payroll:view") public Result<?> detail(@PathVariable Long id)   {
        return Result.ok(service.detail(id));
    }
    @GetMapping("/{id}/preview") @RequiresPermission("payroll:view") public Result<?> preview(@PathVariable Long id)   {
        return Result.ok(service.preview(id));
    }
    @PostMapping("/{id}/confirm") @RequiresPermission("payroll:confirm") public Result<?> confirm(@PathVariable Long id,@RequestBody PayrollDTO d)   {
        return mutation(service.confirm(id,d.getRevision(),d.getCalculationToken()));
    }
    @PostMapping("/{id}/withdraw") @RequiresPermission("payroll:confirm") public Result<?> withdraw(@PathVariable Long id,@RequestBody PayrollDTO d)   {
        return mutation(service.withdraw(id,d.getRevision(),d.getReason()));
    }
    @PostMapping("/{id}/payments") @RequiresPermission("payroll:pay") public Result<?> pay(@PathVariable Long id,@RequestBody PayrollDTO d)   {
        return mutation(service.pay(id,d));
    }
    @GetMapping("/commission") @RequiresPermission("payroll:view") public Result<?> commission(@RequestParam String month,@RequestParam Long userId,@RequestParam java.math.BigDecimal baseAmount,@RequestParam java.math.BigDecimal perOrderAmount) {return Result.ok(service.commissionDetail(month,userId,baseAmount,perOrderAmount));}
    @GetMapping("/commission/defaults") @RequiresPermission("payroll:view") public Result<?> defaults(@RequestParam String month,@RequestParam Long userId) {return Result.ok(commission.defaults(month,userId));}
    @GetMapping("/commission/history") @RequiresPermission("payroll:view") public Result<?> history(@RequestParam String month) {return Result.ok(commission.history(month,null));}
    @PostMapping("/commission/history/{orderId}") @RequiresPermission("payroll:update") public Result<?> review(@PathVariable Long orderId,@RequestBody HistoryReview body) {
        commission.review(body.month,orderId,body.userId,body.confirmedAt,body.excluded,body.reason,com.dji.security.SecurityUtils.getCurrentUserId());return Result.ok(java.util.Collections.singletonMap("reviewed",true));
    }
    @GetMapping("/commission/history/{orderId}/evidence") @RequiresPermission("payroll:view") public Result<?> evidence(@PathVariable Long orderId) {return Result.ok(commission.evidence(orderId));}
    @PostMapping("/commission/reconcile") @RequiresPermission("payroll:update") public Result<?> reconcile(@RequestBody Reconcile body) {
        if (body.from != null || body.until != null) {
            if (!com.dji.security.SecurityUtils.isAdmin() || !com.dji.security.SecurityUtils.hasPermission("payroll:view")) {
                org.springframework.web.context.request.ServletRequestAttributes request =
                        (org.springframework.web.context.request.ServletRequestAttributes) org.springframework.web.context.request.RequestContextHolder.currentRequestAttributes();
                request.getResponse().setStatus(403);
                Result<?> forbidden = Result.fail("仅管理员可核对中断提成");
                forbidden.setCode(403);
                return forbidden;
            }
            return Result.ok(commission.reconcileGap(body.from, body.until, body.dryRun, body.previewToken,
                    com.dji.security.SecurityUtils.getCurrentUserId()));
        }
        java.util.Map<String,Object> result=commission.reconcile(body.month,body.dryRun,body.previewToken,com.dji.security.SecurityUtils.getCurrentUserId());
        if(com.dji.security.SecurityUtils.hasPermission("payroll:view"))return Result.ok(result);
        java.util.Map<String,Object> ack=new java.util.LinkedHashMap<>();for(String key:java.util.Arrays.asList("dryRun","previewToken","updated","ready","manualRequired","beforePolicy","otherMonth","retained"))ack.put(key,result.get(key));return Result.ok(ack);
    }
    @GetMapping("/{id}/snapshots") @RequiresPermission("payroll:view") public Result<?> snapshots(@PathVariable Long id) {return Result.ok(service.settlementSnapshots(id));}
    @GetMapping("/{id}/snapshots/{snapshotId}") @RequiresPermission("payroll:view") public Result<?> snapshot(@PathVariable Long id,@PathVariable Long snapshotId) {return Result.ok(service.settlementSnapshot(id,snapshotId));}
    @lombok.Data public static class Reconcile {private String month;private boolean dryRun=true;private String previewToken;private java.time.LocalDateTime from;private java.time.LocalDateTime until;}
    @lombok.Data public static class HistoryReview {private String month;private Long userId;private java.time.LocalDateTime confirmedAt;private boolean excluded;private String reason;}
}
