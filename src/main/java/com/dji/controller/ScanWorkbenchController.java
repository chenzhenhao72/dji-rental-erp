package com.dji.controller;
import com.dji.common.*;
import com.dji.common.dto.ScanActionDTO;
import com.dji.common.vo.*;
import com.dji.service.scan.ScanWorkbenchService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController
@RequestMapping("/api/order")
@RequiredArgsConstructor
public class ScanWorkbenchController {
    private final ScanWorkbenchService service;
    @GetMapping("/scan/capabilities") @RequiresPermission("rental-order:update")
    public Result<Map<String,Boolean>> capabilities(){return Result.ok(service.capabilities());}
    @GetMapping("/scan/resolve") @RequiresPermission("rental-order:update")
    public Result<ScanResolveVO> resolve(@RequestParam String intent,@RequestParam String codeType,@RequestParam String code){return Result.ok(service.resolve(intent,codeType,code));}
    @PostMapping("/{id}/scan-actions") @RequiresPermission("rental-order:update")
    public Result<ScanActionVO> submit(@PathVariable Long id,@RequestBody ScanActionDTO request){return Result.ok(service.submit(id,request));}
    @GetMapping("/{id}/scan-actions/{requestId}") @RequiresPermission("rental-order:update")
    public Result<ScanActionVO> read(@PathVariable Long id,@PathVariable String requestId){return Result.ok(service.read(id,requestId));}
}
