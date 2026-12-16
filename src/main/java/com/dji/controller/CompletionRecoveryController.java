package com.dji.controller;
import com.dji.common.Result;
import com.dji.common.dto.*;
import com.dji.common.vo.CompletionRecoveryVO;
import com.dji.service.scan.CompletionRecoveryService;
import com.dji.common.RequiresPermission;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import javax.validation.Valid;
@RestController
@RequestMapping("/api/order/{id}/completion-recovery")
@RequiredArgsConstructor
public class CompletionRecoveryController {
    private final CompletionRecoveryService service;
    @GetMapping("/pending")
    @RequiresPermission("rental-order:update")
    public Result<CompletionRecoveryVO> pending(@PathVariable Long id){return Result.ok(service.pending(id));}
    @PostMapping("/check")
    @RequiresPermission("rental-order:update")
    public Result<CompletionRecoveryVO> check(@PathVariable Long id,@Valid @RequestBody CompletionRecoveryCheckDTO request) {
        return Result.ok(service.check(id,request));
    }
    @PostMapping("/continue")
    @RequiresPermission("rental-order:update")
    public Result<CompletionRecoveryVO> resume(@PathVariable Long id,@Valid @RequestBody CompletionRecoveryContinueDTO request) {
        return Result.ok(service.resume(id,request));
    }
}
