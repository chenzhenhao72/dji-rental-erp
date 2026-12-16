package com.dji.controller;

import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.common.dto.xianguanjia.XianguanjiaSenderAddressDTO;
import com.dji.entity.XianguanjiaSenderAddress;
import com.dji.service.XianguanjiaSenderAddressService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 闲管家发货地址库管理（每个店铺可以维护多个寄件地址，发货时选一个）。
 *
 * <p>权限复用店铺管理的 xianguanjia:account:manage，不单独开权限点——
 * 能管店铺凭据的人本来就该能管这个店铺的发货地址。</p>
 */
@Api(tags = "闲管家发货地址")
@RestController
@RequestMapping("/api/xianguanjia/account/{accountId}/sender-address")
@RequiredArgsConstructor
public class XianguanjiaSenderAddressController {

    private final XianguanjiaSenderAddressService addressService;

    @ApiOperation("查询店铺全部发货地址（含停用）")
    @GetMapping
    @RequiresPermission("xianguanjia:account:manage")
    public Result<List<XianguanjiaSenderAddress>> list(@PathVariable Long accountId) {
        return Result.ok(addressService.listByAccount(accountId));
    }

    @ApiOperation("新增发货地址")
    @PostMapping
    @RequiresPermission("xianguanjia:account:manage")
    public Result<XianguanjiaSenderAddress> create(@PathVariable Long accountId,
                                                    @RequestBody XianguanjiaSenderAddressDTO dto) {
        try {
            return Result.ok(addressService.create(accountId, dto.getLabel(), dto.getContactName(),
                    dto.getContactMobile(), dto.getProvName(), dto.getCityName(), dto.getAreaName(),
                    dto.getAddress(), dto.getIsDefault()));
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
    }

    @ApiOperation("编辑发货地址")
    @PutMapping("/{id}")
    @RequiresPermission("xianguanjia:account:manage")
    public Result<XianguanjiaSenderAddress> update(@PathVariable Long accountId, @PathVariable Long id,
                                                    @RequestBody XianguanjiaSenderAddressDTO dto) {
        try {
            return Result.ok(addressService.update(id, dto.getLabel(), dto.getContactName(), dto.getContactMobile(),
                    dto.getProvName(), dto.getCityName(), dto.getAreaName(), dto.getAddress(), dto.getEnabled()));
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
    }

    @ApiOperation("设为该店铺的默认发货地址")
    @PutMapping("/{id}/default")
    @RequiresPermission("xianguanjia:account:manage")
    public Result<Void> setDefault(@PathVariable Long accountId, @PathVariable Long id) {
        addressService.setDefault(id);
        return Result.ok();
    }

    @ApiOperation("删除发货地址")
    @DeleteMapping("/{id}")
    @RequiresPermission("xianguanjia:account:manage")
    public Result<Void> delete(@PathVariable Long accountId, @PathVariable Long id) {
        addressService.delete(id);
        return Result.ok();
    }
}
