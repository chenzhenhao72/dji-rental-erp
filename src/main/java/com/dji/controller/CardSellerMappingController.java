package com.dji.controller;

import com.dji.common.Result;
import com.dji.common.RequiresPermission;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import lombok.RequiredArgsConstructor;
import java.util.*;
@RestController
@RequestMapping("/api/storage-card/seller-bindings")
@RequiredArgsConstructor
public class CardSellerMappingController {
    private final JdbcTemplate db;
    @org.springframework.beans.factory.annotation.Value("${CARD_SELLER_IDS:}")
    private String sellerIds = "";
    private boolean allowed(String account) {
        return account != null && account.matches("[1-9][0-9]{0,18}")
            && Arrays.asList(sellerIds.split(",")).contains(account);
    }
    @GetMapping
    @RequiresPermission("storage-card:product:update")
    public Result<?> list(@RequestParam long productId){
        return Result.ok(db.queryForList("SELECT CAST(account_id AS CHAR) accountId,item_id itemId,sold_spec spec FROM storage_card_seller_mapping WHERE product_id=? ORDER BY account_id,item_id,sold_spec",productId));
    }
    @GetMapping("/reviews")
    @RequiresPermission("storage-card:product:update")
    public Result<?> reviews(){
        return Result.ok(db.queryForList("SELECT CAST(account_id AS CHAR) accountId,external_no orderNo,reason,first_seen firstSeen FROM storage_card_sync_review ORDER BY first_seen DESC LIMIT 100"));
    }
    @PostMapping
    @RequiresPermission("storage-card:product:update")
    public Result<?> bind(@RequestBody Map<String,String> body){
        String account=body.get("accountId"),item=body.get("itemId"),spec=body.get("spec"),product=body.get("productId");
        if(!allowed(account)||item==null||!item.matches("[0-9]{1,64}")||spec==null||spec.trim().isEmpty()||spec.length()>180||product==null||!product.matches("[0-9]{1,19}"))return Result.fail("店铺、商品编号或成交规格无效");
        try {
            int rows=db.update("INSERT INTO storage_card_seller_mapping(account_id,item_id,sold_spec,product_id) SELECT ?,?,?,id FROM storage_card_product WHERE id=? AND status=1 AND delete_status=0",account,item,spec.trim(),product);
            return rows==1?Result.ok("已绑定"):Result.fail("商品规格未启用");
        } catch(org.springframework.dao.DuplicateKeyException e){return Result.fail("此店铺链接和成交规格已绑定，请先核对原绑定");}
    }
    @DeleteMapping
    @RequiresPermission("storage-card:product:update")
    public Result<?> unbind(@RequestParam long productId,@RequestParam long accountId,@RequestParam String itemId,@RequestParam String spec){
        db.update("DELETE FROM storage_card_seller_mapping WHERE product_id=? AND account_id=? AND item_id=? AND sold_spec=?",productId,accountId,itemId,spec);
        return Result.ok("已解除");
    }
}
