package com.dji.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.common.dto.LogisticsTrackDTO;
import com.dji.common.vo.LogisticsTrackVO;
import com.dji.entity.LogisticsTrack;
import com.dji.repository.LogisticsTrackRepository;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 物流轨迹管理接口。
 * 官方API查不到时，用本接口维护的本地数据兜底。
 */
@Api(tags = "物流轨迹管理")
@RestController
@RequestMapping("/api/logistics-track")
@RequiredArgsConstructor
public class LogisticsTrackController {

    private final LogisticsTrackRepository logisticsTrackRepository;

    @ApiOperation("查询快递单号的物流轨迹（本地记录）")
    @GetMapping("/query/{trackingNo}")
    @RequiresPermission("logistics-track:list")
    public Result<List<LogisticsTrackVO>> query(@PathVariable String trackingNo) {
        LambdaQueryWrapper<LogisticsTrack> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(LogisticsTrack::getTrackingNo, trackingNo)
               .orderByAsc(LogisticsTrack::getScanTime);
        List<LogisticsTrackVO> list = logisticsTrackRepository.selectList(wrapper)
                .stream()
                .map(this::toVO)
                .collect(Collectors.toList());
        return Result.ok(list);
    }

    @ApiOperation("分页查询所有物流轨迹记录")
    @GetMapping("/list")
    @RequiresPermission("logistics-track:list")
    public Result<Page<LogisticsTrack>> list(
            @RequestParam(defaultValue = "1") int current,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String trackingNo) {
        Page<LogisticsTrack> page = new Page<>(current, size);
        LambdaQueryWrapper<LogisticsTrack> wrapper = new LambdaQueryWrapper<>();
        if (trackingNo != null && !trackingNo.isEmpty()) {
            wrapper.eq(LogisticsTrack::getTrackingNo, trackingNo);
        }
        wrapper.orderByDesc(LogisticsTrack::getScanTime);
        Page<LogisticsTrack> result = logisticsTrackRepository.selectPage(page, wrapper);
        return Result.ok(result);
    }

    @ApiOperation("新增物流轨迹记录")
    @PostMapping("/add")
    @RequiresPermission("logistics-track:create")
    public Result<Void> add(@RequestBody LogisticsTrackDTO dto) {
        LogisticsTrack entity = new LogisticsTrack();
        entity.setTrackingNo(dto.getTrackingNo());
        entity.setOrderId(dto.getOrderId());
        entity.setCompanyCode(dto.getCompanyCode());
        entity.setCompanyName(dto.getCompanyName());
        entity.setScanTime(dto.getScanTime());
        entity.setStatus(dto.getStatus());
        entity.setLocation(dto.getLocation());
        entity.setDescription(dto.getDescription());
        logisticsTrackRepository.insert(entity);
        return Result.ok(null);
    }

    @ApiOperation("删除物流轨迹记录")
    @DeleteMapping("/delete/{id}")
    @RequiresPermission("logistics-track:delete")
    public Result<Void> delete(@PathVariable Long id) {
        logisticsTrackRepository.deleteById(id);
        return Result.ok(null);
    }

    @ApiOperation("批量检查哪些快递单号已录入过轨迹")
    @PostMapping("/check-imported")
    @RequiresPermission("logistics-track:list")
    public Result<List<String>> checkImported(@RequestBody List<String> trackingNos) {
        if (trackingNos == null || trackingNos.isEmpty()) {
            return Result.ok(new java.util.ArrayList<>());
        }
        LambdaQueryWrapper<LogisticsTrack> wrapper = new LambdaQueryWrapper<>();
        wrapper.in(LogisticsTrack::getTrackingNo, trackingNos)
               .select(LogisticsTrack::getTrackingNo)
               .groupBy(LogisticsTrack::getTrackingNo);
        List<LogisticsTrack> imported = logisticsTrackRepository.selectList(wrapper);
        List<String> importedNos = imported.stream()
                .map(LogisticsTrack::getTrackingNo)
                .collect(Collectors.toList());
        return Result.ok(importedNos);
    }

    private LogisticsTrackVO toVO(LogisticsTrack entity) {
        LogisticsTrackVO vo = new LogisticsTrackVO();
        vo.setTrackingNo(entity.getTrackingNo());
        vo.setCompanyName(entity.getCompanyName());
        vo.setScanTime(entity.getScanTime() != null ? entity.getScanTime().toString() : null);
        vo.setStatusCode(entity.getStatus());
        vo.setStatusText(getStatusText(entity.getStatus()));
        vo.setLocation(entity.getLocation());
        vo.setDescription(entity.getDescription());
        vo.setLocalRecord(true);
        return vo;
    }

    private String getStatusText(String code) {
        if (code == null) return "";
        switch (code) {
            case "COLLECTED":   return "已揽收";
            case "IN_TRANSIT":  return "运输中";
            case "DELIVERING":  return "派送中";
            case "SIGNED":      return "已签收";
            case "EXCEPTION":   return "异常";
            default:            return code;
        }
    }
}
