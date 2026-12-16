package com.dji.controller;
import com.dji.common.*;
import com.dji.common.dto.BenefitReconcileDTO;
import com.dji.entity.RentalOrderBenefit;
import com.dji.service.benefit.*;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.*;
@RestController @RequestMapping("/api") @RequiredArgsConstructor
public class RentalBenefitController {
    private final RentalBenefitService benefits;
    private final BenefitProductService products;
    @GetMapping("/order/benefit-options") @RequiresPermission("xianyu:seller:list")
    public Result<Map<String,Object>> options(@RequestParam(required=false)Long rentalOrderId,
            @RequestParam(required=false)String mainOrderNo,@RequestParam(required=false)String buyerNick,
            @RequestParam(required=false)String keyword){return Result.ok(benefits.options(rentalOrderId,mainOrderNo,buyerNick,keyword));}
    @GetMapping("/order-benefits/{id}")
    public Result<Map<String,Object>> detail(@PathVariable Long id){return Result.ok(benefits.detail(id));}
    @PostMapping("/order-benefits/{id}/reconcile") @RequiresPermission("rental-order:update")
    public Result<RentalOrderBenefit> reconcile(@PathVariable Long id,@RequestBody BenefitReconcileDTO request){return Result.ok(benefits.reconcile(id,request));}
    @GetMapping("/order-benefits/summary") @RequiresPermission("xianyu:seller:list")
    public Result<Map<String,Object>> summary(){return Result.ok(benefits.summary());}
    @PutMapping("/xianyu/seller/account/{id}/benefit-products") @RequiresPermission("xianyu:seller:cookie")
    public Result<List<String>> configure(@PathVariable Long id,@RequestBody ProductRequest request){
        if(request==null||request.getProductIds()==null)throw new IllegalArgumentException("请提交权益商品列表，空列表表示停用新商品识别");
        return Result.ok(products.configure(id,request.getProductIds()));
    }
    @Data public static class ProductRequest { private List<String> productIds; }
}
