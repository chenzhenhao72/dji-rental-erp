//package com.dji.controller;
//
//import com.dji.common.PageDTO;
//import com.dji.common.PageVO;
//import com.dji.common.RequiresPermission;
//import com.dji.common.dto.RentalScheduleDTO;
//import com.dji.common.Result;
//import com.dji.entity.RentalSchedule;
//import com.dji.service.RentalScheduleService;
//import io.swagger.annotations.Api;
//import io.swagger.annotations.ApiOperation;
//import lombok.RequiredArgsConstructor;
//import org.springframework.validation.annotation.Validated;
//import org.springframework.web.bind.annotation.*;
//
//import java.time.LocalDate;
//import java.util.List;
//
///**
// * 租赁排期管理接口
// */
//@Api(tags = "租赁排期管理")
//@RestController
//@RequestMapping("/api/rental")
//@RequiredArgsConstructor
//public class RentalScheduleController {
//
//    private final RentalScheduleService rentalScheduleService;
//
//    @ApiOperation("查询设备排期")
//    @GetMapping("/equipment/{equipmentId}")
//    @RequiresPermission("rental-schedule:list")
//    public Result<List<RentalSchedule>> getByEquipmentId(@PathVariable Long equipmentId) {
//        return Result.ok(rentalScheduleService.getByEquipmentId(equipmentId));
//    }
//
//    @ApiOperation("检查设备可用性")
//    @GetMapping("/check")
//    @RequiresPermission("rental-schedule:list")
//    public Result<Boolean> checkAvailable(@RequestParam Long equipmentId,
//                                          @RequestParam LocalDate startDate,
//                                          @RequestParam LocalDate endDate) {
//        return Result.ok(rentalScheduleService.isAvailable(equipmentId, startDate, endDate));
//    }
//
//    @ApiOperation("新增排期")
//    @PostMapping
//    @RequiresPermission("rental-schedule:create")
//    public Result<Void> add(@Validated(RentalScheduleDTO.AddValidator.class) @RequestBody RentalScheduleDTO dto) {
//        RentalSchedule schedule = new RentalSchedule();
//        schedule.setEquipmentId(dto.getEquipmentId());
//        schedule.setStartDate(dto.getStartDate());
//        schedule.setEndDate(dto.getEndDate());
//        schedule.setType(dto.getType());
//        schedule.setStatus(dto.getStatus());
//        schedule.setCustomerName(dto.getCustomerName());
//        schedule.setCustomerMobile(dto.getCustomerMobile());
//        schedule.setPrice(dto.getPrice());
//        schedule.setDeposit(dto.getDeposit());
//        schedule.setRemark(dto.getRemark());
//        rentalScheduleService.add(schedule);
//        return Result.ok();
//    }
//
//    @ApiOperation("修改排期")
//    @PutMapping
//    @RequiresPermission("rental-schedule:update")
//    public Result<Void> update(@RequestBody RentalScheduleDTO dto) {
//        RentalSchedule schedule = new RentalSchedule();
//        schedule.setId(dto.getId());
//        schedule.setEquipmentId(dto.getEquipmentId());
//        schedule.setStartDate(dto.getStartDate());
//        schedule.setEndDate(dto.getEndDate());
//        schedule.setType(dto.getType());
//        schedule.setStatus(dto.getStatus());
//        schedule.setCustomerName(dto.getCustomerName());
//        schedule.setCustomerMobile(dto.getCustomerMobile());
//        schedule.setPrice(dto.getPrice());
//        schedule.setDeposit(dto.getDeposit());
//        schedule.setRemark(dto.getRemark());
//        rentalScheduleService.update(schedule);
//        return Result.ok();
//    }
//
//    @ApiOperation("删除排期")
//    @DeleteMapping("/{id}")
//    @RequiresPermission("rental-schedule:delete")
//    public Result<Void> delete(@PathVariable Long id) {
//        rentalScheduleService.delete(id);
//        return Result.ok();
//    }
//
//    @ApiOperation("更新排期状态")
//    @PutMapping("/status/{id}")
//    @RequiresPermission("rental-schedule:update")
//    public Result<Void> updateStatus(@PathVariable Long id, @RequestParam String status) {
//        rentalScheduleService.updateStatus(id, status);
//        return Result.ok();
//    }
//}
