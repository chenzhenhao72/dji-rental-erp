package com.dji.controller;

import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.entity.ProfitShareGroup;
import com.dji.entity.ProfitShareMember;
import com.dji.entity.ProfitShareSettlement;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dji.repository.ProfitShareGroupRepository;
import com.dji.service.ProfitShareCalculateService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Api(tags="分账管理")
@RestController
@RequestMapping("/api/profit-share")
@RequiredArgsConstructor
public class ProfitShareController {

    private final ProfitShareGroupRepository groupRepository;
    private final ProfitShareCalculateService profitShareService;
    private final com.dji.service.LegacyHistorySettlementArchiveService legacyHistoryService;

    @ApiOperation("分页查询分账组")
    @GetMapping("/group/list")
    @RequiresPermission("profit-share:list")
    public Result<Page<ProfitShareGroup>> listGroups(
            @RequestParam(defaultValue = "1") int current,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) String keyword) {
        Page<ProfitShareGroup> page = new Page<>(current, size);
        LambdaQueryWrapper<ProfitShareGroup> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isEmpty()) {
            wrapper.like(ProfitShareGroup::getName, keyword);
        }
        wrapper.orderByDesc(ProfitShareGroup::getCreateTime);
        Page<ProfitShareGroup> result = groupRepository.selectPage(page, wrapper);
        return Result.ok(result);
    }

    @ApiOperation("新增分账组")
    @PostMapping("/group")
    @RequiresPermission("profit-share:create")
    public Result<Void> addGroup(@RequestBody ProfitShareGroup group) {
        groupRepository.insert(group);
        return Result.ok();
    }

    @ApiOperation("修改分账组")
    @PutMapping("/group")
    @RequiresPermission("profit-share:update")
    public Result<Void> updateGroup(@RequestBody ProfitShareGroup group) {
        groupRepository.updateById(group);
        return Result.ok();
    }

    @ApiOperation("删除分账组")
    @DeleteMapping("/group/{id}")
    @RequiresPermission("profit-share:delete")
    public Result<Void> deleteGroup(@PathVariable Long id) {
        groupRepository.deleteById(id);
        return Result.ok();
    }

    @ApiOperation("查询分账组成员")
    @GetMapping("/member/list/{groupId}")
    @RequiresPermission("profit-share:list")
    public Result<List<ProfitShareMember>> listMembers(@PathVariable Long groupId) {
        return Result.ok(profitShareService.getMembers(groupId));
    }

    @ApiOperation("保存分账组成员（整组覆盖）")
    @PostMapping("/member/save/{groupId}")
    @RequiresPermission("profit-share:saveMembers")
    public Result<Void> saveMembers(@PathVariable Long groupId, @RequestBody List<ProfitShareMember> members) {
        profitShareService.saveMembers(groupId, members);
        return Result.ok();
    }

    @ApiOperation("计算分账结果（按月份自动统计）")
    @GetMapping("/calculate")
    @RequiresPermission("profit-share:calculate")
    public Result<Map<String, Object>> calculate(
            @RequestParam Long groupId,
            @RequestParam String month) {
        return Result.ok(profitShareService.calculate(groupId, month));
    }

    @ApiOperation("查询分账结算状态")
    @GetMapping("/settlement")
    @RequiresPermission("profit-share:list")
    public Result<ProfitShareSettlement> getSettlement(@RequestParam Long groupId, @RequestParam String month) {
        return Result.ok(profitShareService.getSettlement(groupId, month));
    }

    @ApiOperation("更新分账结算状态")
    @PostMapping("/settlement")
    @RequiresPermission("profit-share:settle")
    public Result<Void> updateSettlement(@RequestBody Map<String, Object> body) {
        Long groupId = Long.valueOf(body.get("groupId").toString());
        String month = body.get("month").toString();
        String status = body.get("status").toString();
        String resultData = body.containsKey("resultData") ? body.get("resultData").toString() : null;
        profitShareService.updateSettlement(groupId, month, status, resultData);
        return Result.ok();
    }

    @ApiOperation("查询有数据的月份列表（带状态）")
    @GetMapping("/available-months")
    @RequiresPermission("profit-share:calculate")
    public Result<List<Map<String, Object>>> availableMonths(@RequestParam Long groupId) {
        return Result.ok(profitShareService.getAvailableMonths(groupId));
    }

    @ApiOperation("分页查询旧站已结算分账历史（只读，不参与新分账）")
    @GetMapping("/legacy-history/page")
    @RequiresPermission("profit-share:list")
    public Result<Page< com.dji.entity.LegacyHistorySettlementArchive>> legacyHistory(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "20") long size,
            @RequestParam(required = false) String month) {
        return Result.ok(legacyHistoryService.page(current, size, month));
    }
}
