package com.dji.controller;

import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.common.vo.OpsPlanVO;
import com.dji.service.OpsPlanService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@Api(tags = "运营计划")
@RestController
@RequestMapping("/api/ops-plan")
@RequiredArgsConstructor
public class OpsPlanController {

    private final OpsPlanService opsPlanService;
    @org.springframework.beans.factory.annotation.Autowired
    private com.dji.service.DirectShipContextService directShipContextService;

    @ApiOperation("查询运营计划")
    @GetMapping
    @RequiresPermission("ops-plan:list")
    public Result<OpsPlanVO> getPlan(@RequestParam(defaultValue = "today") String scope) {
        return Result.ok(opsPlanService.getPlan(scope));
    }

    @ApiOperation("查询绿色直发计划的排期上下文")
    @GetMapping("/{id}/direct-ship-context")
    @RequiresPermission("ops-plan:list")
    public Result<com.dji.common.vo.DirectShipContextVO> directShipContext(
            @PathVariable Long id,
            @RequestParam(required = false) Long planId,
            @RequestParam(required = false) Integer windowDays,
            @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
            @RequestParam(required = false) java.time.LocalDate anchorDate) {
        return Result.ok(directShipContextService.getContext(id, planId, windowDays, anchorDate));
    }

    @ApiOperation("查询操作日志")
    @GetMapping("/logs")
    @RequiresPermission("ops-plan:list")
    public Result<Map<String, Object>> getLogs(
            @RequestParam(defaultValue = "1") int current,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "") String dateScope) {
        return Result.ok(opsPlanService.getLogs(current, size, keyword, dateScope));
    }
}
