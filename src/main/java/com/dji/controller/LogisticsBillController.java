package com.dji.controller;

import com.dji.common.Auditable;
import com.dji.common.PageDTO;
import com.dji.common.PageVO;
import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.common.dto.logisticsbill.LogisticsBillApplyDTO;
import com.dji.common.dto.logisticsbill.LogisticsBillBindDTO;
import com.dji.common.dto.logisticsbill.LogisticsBillQueryDTO;
import com.dji.common.vo.logisticsbill.LogisticsBillBatchDetailVO;
import com.dji.common.vo.logisticsbill.LogisticsBillPageVO;
import com.dji.common.vo.logisticsbill.LogisticsBillPreviewVO;
import com.dji.entity.LogisticsBillBatch;
import com.dji.entity.LogisticsBillItem;
import com.dji.service.logisticsbill.LogisticsBillApplyResult;
import com.dji.service.logisticsbill.LogisticsBillApplyService;
import com.dji.service.logisticsbill.LogisticsBillService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import javax.validation.Valid;

@Api(tags = "物流账单")
@RestController
@RequestMapping("/api/logistics-bills")
@RequiredArgsConstructor
public class LogisticsBillController {
    private final LogisticsBillService billService;
    private final LogisticsBillApplyService applyService;

    @ApiOperation("分页查询物流账单")
    @GetMapping("/page")
    @RequiresPermission("logistics-bill:list")
    public Result<LogisticsBillPageVO> page(LogisticsBillQueryDTO dto) {
        return Result.ok(billService.page(dto));
    }

    @ApiOperation("查询物流账单明细")
    @GetMapping("/{id}")
    @RequiresPermission("logistics-bill:list")
    public Result<LogisticsBillItem> detail(@PathVariable Long id) {
        return Result.ok(billService.detail(id));
    }

    @ApiOperation("预览并保存顺丰App账单")
    @PostMapping("/import/preview")
    @RequiresPermission("logistics-bill:import")
    @Auditable(module = "物流账单", action = "导入预览", target = "#file.originalFilename", detail = "'只解析并匹配，不修改订单成本'")
    public Result<LogisticsBillPreviewVO> preview(@RequestParam("file") MultipartFile file) {
        return Result.ok(billService.preview(file));
    }

    @ApiOperation("绑定账单与租赁订单")
    @PutMapping("/{id}/bind")
    @RequiresPermission("logistics-bill:bind")
    @Auditable(module = "物流账单", action = "绑定订单", target = "#id", detail = "'不修改订单运单号'")
    public Result<LogisticsBillItem> bind(@PathVariable Long id, @Valid @RequestBody LogisticsBillBindDTO dto) {
        return Result.ok(billService.bind(id, dto.getRentalOrderId()));
    }

    @ApiOperation("批量确认并回填订单成本")
    @PostMapping("/batches/{batchId}/apply")
    @RequiresPermission("logistics-bill:apply")
    @Auditable(module = "物流账单", action = "批量回填", target = "#batchId", detail = "'仅回填仍为零成本且镜像一致的订单'")
    public Result<LogisticsBillApplyResult> apply(@PathVariable Long batchId,
                                                   @Valid @RequestBody LogisticsBillApplyDTO dto) {
        return Result.ok(applyService.apply(batchId, dto.getItemIds()));
    }

    @ApiOperation("分页查询导入批次")
    @GetMapping("/batches")
    @RequiresPermission("logistics-bill:list")
    public Result<PageVO<LogisticsBillBatch>> batches(PageDTO dto) {
        return Result.ok(billService.batches(dto));
    }

    @ApiOperation("查询导入批次")
    @GetMapping("/batches/{batchId}")
    @RequiresPermission("logistics-bill:list")
    public Result<LogisticsBillBatchDetailVO> batch(@PathVariable Long batchId) {
        return Result.ok(billService.batch(batchId));
    }

    @ApiOperation("按批次回滚物流费用")
    @PostMapping("/batches/{batchId}/rollback")
    @RequiresPermission("logistics-bill:rollback")
    @Auditable(module = "物流账单", action = "批次回滚", target = "#batchId", detail = "'仅恢复仍与回填后镜像一致的订单'")
    public Result<LogisticsBillApplyResult> rollback(@PathVariable Long batchId) {
        return Result.ok(applyService.rollback(batchId));
    }
}
