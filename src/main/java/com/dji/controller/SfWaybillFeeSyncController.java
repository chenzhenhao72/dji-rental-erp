package com.dji.controller;

import com.dji.common.Auditable;
import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.security.SecurityUtils;
import com.dji.service.sf.SfWaybillFeeSyncPersistence;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 顺丰费用补齐的受限运维入口。 */
@RestController
@RequestMapping("/api/sf-fee-sync")
@RequiredArgsConstructor
public class SfWaybillFeeSyncController {
    private final SfWaybillFeeSyncPersistence persistence;

    @PostMapping("/permission-resume")
    @RequiresPermission("rental-order:update")
    @Auditable(module = "顺丰费用补齐", action = "恢复查询", target = "顺丰费用查询", detail = "'清除A1004熔断，下一轮按开关和队列执行'")
    public Result<Void> resumePermissionCircuit() {
        if (!SecurityUtils.isAdmin()) throw new IllegalArgumentException("仅管理员可恢复顺丰费用自动查询");
        persistence.resumePermissionCircuit();
        return Result.ok();
    }

    @PostMapping("/runs/{runId}/rollback")
    @RequiresPermission("rental-order:update")
    @Auditable(module = "顺丰费用补齐", action = "回滚批次", target = "#runId", detail = "'仅恢复仍保持回填后镜像的订单成本和利润'")
    public Result<Integer> rollback(@PathVariable String runId) {
        if (!SecurityUtils.isAdmin()) throw new IllegalArgumentException("仅管理员可回滚顺丰费用补齐批次");
        return Result.ok(persistence.rollbackRun(runId));
    }
}
