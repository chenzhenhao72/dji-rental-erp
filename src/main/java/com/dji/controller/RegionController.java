package com.dji.controller;

import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.service.RegionService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Api(tags = "区域数据")
@RestController
@RequestMapping("/api/region")
@RequiredArgsConstructor
public class RegionController {

    private final RegionService regionService;

    @ApiOperation("查询省份列表（支持模糊搜索）")
    @GetMapping("/provinces")
    @RequiresPermission("region:list")
    public Result<List<Map<String, Object>>> getProvinces(@RequestParam(required = false) String keyword) {
        return Result.ok(regionService.getProvinces(keyword));
    }

    @ApiOperation("根据省份ID查询城市列表（支持模糊搜索）")
    @GetMapping("/cities")
    @RequiresPermission("region:list")
    public Result<List<Map<String, Object>>> getCities(@RequestParam Integer provId,
                                                       @RequestParam(required = false) String keyword) {
        return Result.ok(regionService.getCities(provId, keyword));
    }

    @ApiOperation("根据城市ID查询区县列表（支持模糊搜索）")
    @GetMapping("/areas")
    @RequiresPermission("region:list")
    public Result<List<Map<String, Object>>> getAreas(@RequestParam Integer cityId,
                                                       @RequestParam(required = false) String keyword) {
        return Result.ok(regionService.getAreas(cityId, keyword));
    }
}
