package com.dji.service.storagecard;

import com.dji.entity.*;
import com.dji.repository.*;
import com.dji.common.dto.xianyu.seller.*;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.*;
import java.math.BigDecimal;
import java.util.*;

@Service
@RequiredArgsConstructor
public class CardSellerSync {
    private final JdbcTemplate db;
    @org.springframework.beans.factory.annotation.Value("${CARD_SELLER_IDS:}")
    private String sellerIds = "";
    private boolean allowed(String account) {
        return account != null && account.matches("[1-9][0-9]{0,18}")
            && Arrays.asList(sellerIds.split(",")).contains(account);
    }
    private final StorageCardOrderService ledger;
    private final StorageCardProductRepository products;
    private final PlatformMerchantRepository merchants;

    private volatile String dbGate="";
    private volatile long nextRead;
    private synchronized String gate(){

        if(System.currentTimeMillis()>=nextRead){
            List<java.sql.Timestamp> gates=db.queryForList("SELECT cutover_local FROM storage_card_sync_release WHERE singleton=1 AND enabled=1",java.sql.Timestamp.class);
            dbGate=gates.size()==1?gates.get(0).toLocalDateTime().toString():"";
            nextRead=System.currentTimeMillis()+5000;
        }
        return dbGate;
    }
    public boolean handlesMerchantTitle(Long merchant,String title,String item) {
        if(merchant==null||gate().isEmpty()||bundle(title))return false;
        if(mappedSale(merchant,item))return true;
        return standalone(title) && db.queryForList("SELECT CAST(id AS CHAR) FROM xianyu_seller_account WHERE platform_merchant_id=?",String.class,merchant).stream().anyMatch(this::allowed);
    }
    public static boolean bundle(String title) {
        return title!=null && title.matches("(?is).*(租赁|出租|免押|短租|日租|套餐含|随机附|赠送|(?:带|含|配|送|附).{0,8}(内存卡|存储卡|G[B]?卡)).*");
    }
    static LocalDateTime time(String s) {
        try {return LocalDateTime.parse(s.trim().replace(' ','T'));} catch(RuntimeException e){return null;}
    }
    static String spec(List<String> lines,List<String> mapped) {
        if(lines==null)return null;
        Set<String> found=new HashSet<>();
        for(String line:lines) if(line!=null && mapped.contains(line.trim()))found.add(line.trim());
        return found.size()==1?found.iterator().next():null;
    }
    // Compare totals against quantity-scaled boundaries. No division/rounding at thresholds.
    static String capacityByPrice(BigDecimal paid, BigDecimal freight, int quantity) {
        if(quantity<=0 || paid==null || freight==null || freight.signum()<0)return null;
        BigDecimal goods=paid.subtract(freight), q=BigDecimal.valueOf(quantity);
        if(goods.signum()<=0)return null;
        if(goods.compareTo(q.multiply(BigDecimal.valueOf(150)))<=0)return "128GB";
        if(goods.compareTo(q.multiply(BigDecimal.valueOf(200)))>=0 &&
           goods.compareTo(q.multiply(BigDecimal.valueOf(300)))<=0)return "256GB";
        return null;
    }
    static boolean standalone(String title) {
        if(title==null || bundle(title))return false;
        String t=title.trim();
        return (t.matches("(?is).*(?:闪迪|Sandisk).*(?:TF卡|SD卡|内存卡|存储卡).*") || t.matches("(?is)^(?:全新|原装|正品|高速|包邮|单卖|闪迪|SanDisk|\\s)*(?:内存卡|存储卡|microSD卡|TF卡|SD卡).*")) &&
            !t.matches("(?is).*(相机|Pocket|套装|套餐|读卡器|空盒|卡套|混装|租|金士顿|三星).*");
    }
    private boolean review(XianyuSellerAccount a,String no,String why) {
        db.update("INSERT INTO storage_card_sync_review(account_id,external_no,reason) VALUES(?,?,?) ON DUPLICATE KEY UPDATE reason=VALUES(reason)",a.getId(),no,why);
        return true;
    }
    public boolean mappedSale(Long merchant,String item) {
        return merchant!=null && item!=null && !gate().isEmpty() &&
             db.queryForObject("SELECT COUNT(*) FROM storage_card_seller_mapping m JOIN xianyu_seller_account a ON a.id=m.account_id WHERE a.platform_merchant_id=? AND m.item_id=?",Integer.class,merchant,item)>0;
    }
    public boolean needsDetail(XianyuSellerAccount account, NormalizedSoldOrder n) {
        LocalDateTime paid=time(n.getPaidAt()),start=time(gate());
        if(start==null || account==null || (paid!=null && paid.isBefore(start)) ||
                !(standalone(n.getGoodsTitle()) || mappedSale(account.getPlatformMerchantId(),n.getItemId()))) return false;
        boolean shippingDue=n.getConsignAt()!=null && !n.getConsignAt().trim().isEmpty();
        if(!shippingDue && paid!=null && n.getShippingFee()!=null && n.getQuantity()!=null && n.getAmount()!=null)return false;
        return db.queryForObject("SELECT COUNT(*) FROM storage_card_order WHERE platform_merchant_id=? AND external_order_no=? AND (delete_status=1 OR (tracking_no IS NOT NULL AND tracking_no<>'' AND logistics_company_id IS NOT NULL))",Integer.class,account.getPlatformMerchantId(),n.getOrderId())==0;
    }
    private void shipping(XianyuSellerAccount a,String no,Long id,JsonNode raw) {
        if(raw==null)return;
        for(String path:new String[]{"", "/module", "/module/logisticsVO", "/logisticsVO"}) {
            JsonNode node=raw.at(path);
            String tracking=node.path("waybillNo").asText("").trim(),name=node.path("expressName").asText("").trim();
            if(!tracking.matches("[A-Za-z0-9-]{5,64}")||name.isEmpty())continue;
            List<Map<String,Object>> companies=db.queryForList("SELECT id,name,code FROM logistics_company WHERE name=? AND status=1 AND delete_status=0",name);
            if(companies.size()!=1){review(a,no,"CHECK_CARRIER");return;}
            Map<String,Object> company=companies.get(0);
            db.update("UPDATE storage_card_order SET tracking_no=COALESCE(NULLIF(tracking_no,''),?),logistics_company_id=COALESCE(logistics_company_id,?),logistics_company_name=COALESCE(NULLIF(logistics_company_name,''),?),logistics_company_code=COALESCE(NULLIF(logistics_company_code,''),?),version=version+1 WHERE id=? AND delete_status=0 AND fulfillment_method='EXPRESS' AND (tracking_no IS NULL OR tracking_no='' OR tracking_no=?) AND (logistics_company_id IS NULL OR logistics_company_id=?) AND (logistics_company_name IS NULL OR logistics_company_name='' OR logistics_company_name=?) AND (logistics_company_code IS NULL OR logistics_company_code='' OR logistics_company_code=?) AND (tracking_no IS NULL OR tracking_no='' OR logistics_company_id IS NULL OR logistics_company_name IS NULL OR logistics_company_name='' OR logistics_company_code IS NULL OR logistics_company_code='')",tracking,company.get("id"),name,company.get("code"),id,tracking,company.get("id"),name,company.get("code"));
            return;
        }
    }
    @Transactional
    public boolean route(XianyuSellerAccount a,NormalizedSoldOrder n,SoldOrderItem item,JsonNode raw) {
        if(gate().isEmpty() || a==null || !allowed(String.valueOf(a.getId())))return false;
        LocalDateTime start=time(gate()); if(start==null)throw new IllegalStateException("无效的存储卡上线时间");
        if(bundle(n.getGoodsTitle()))return false;
        List<String> keys=db.queryForList("SELECT sold_spec FROM storage_card_seller_mapping WHERE account_id=? AND item_id=?",String.class,a.getId(),n.getItemId());
        boolean cardTitle=n.getGoodsTitle()!=null && n.getGoodsTitle().matches("(?is).*(内存卡|存储卡|TF卡|SD卡).*");
        if(keys.isEmpty() && (!cardTitle || (n.getGoodsTitle().matches("(?is).*(pocket|相机|无人机|影石|insta360).*") && !standalone(n.getGoodsTitle()))))return false;
        String no=n.getOrderId();
        LocalDateTime paid=time(n.getPaidAt());
        if(paid==null)return time(n.getCreatedAt())!=null && !time(n.getCreatedAt()).isBefore(start) ? review(a,no,"PAYMENT_TIME_UNKNOWN") : true;
        if(paid.isBefore(start))return true;
        if(a.getPlatformMerchantId()==null)return review(a,no,"MERCHANT_MISSING");
        List<Long> locked=db.queryForList("SELECT id FROM platform_merchant WHERE id=? AND delete_status=0 FOR UPDATE",Long.class,a.getPlatformMerchantId());
        if(locked.isEmpty())return review(a,no,"MERCHANT_MISSING");
        if(n.getOrderStatus()!=null && (n.getOrderStatus().contains("退款成功") || n.getOrderStatus().contains("已退款")))return review(a,no,"REFUND_CONFIRMED");
        List<Long> existing=db.queryForList("SELECT id FROM storage_card_order WHERE platform_merchant_id=? AND external_order_no=?",Long.class,a.getPlatformMerchantId(),no);
        if(!existing.isEmpty()){db.update("UPDATE storage_card_sync_receipt SET observations=LEAST(2,observations+1) WHERE account_id=? AND external_no=? AND ledger_id=? AND observations<2",a.getId(),no,existing.get(0));shipping(a,no,existing.get(0),raw);return true;}
        if(n.getOrderStatus()==null || !Arrays.asList("待发货","已付款","等待卖家发货","待收货","已发货","等待买家收货","交易成功","已完成").contains(n.getOrderStatus().trim()))return review(a,no,"CHECK_ORDER_STATUS");
        if(db.queryForObject("SELECT COUNT(*) FROM rental_order WHERE order_no=?",Integer.class,no)>0)return review(a,no,"RENTAL_CONFLICT");
        String selected=spec(item.getItemVO()==null?null:item.getItemVO().getItemInfoLines(),keys);
        BigDecimal amount; int qty;
        try {amount=new BigDecimal(item.getPriceVO().getTotalPrice().trim().replaceFirst("^[¥￥]",""));qty=Integer.parseInt(item.getPriceVO().getBuyNum());if(qty<1||amount.signum()<=0)throw new NumberFormatException();}
        catch(RuntimeException e){return review(a,no,"CHECK_PAID_AMOUNT_QUANTITY");}
        String capacity=capacityByPrice(amount,n.getShippingFee(),qty);
        List<String> lines=item.getItemVO()==null?null:item.getItemVO().getItemInfoLines();
        Set<String> explicit=new HashSet<>();
        if(lines!=null)for(String line:lines){
            java.util.regex.Matcher matcher=java.util.regex.Pattern.compile("(?i)(?<![0-9])([0-9]{1,4})\\s*G(?:B)?(?![A-Za-z])").matcher(line==null?"":line);
            while(matcher.find())explicit.add(matcher.group(1)+"GB");
        }
        if(explicit.isEmpty() && n.getGoodsTitle()!=null) {
            Set<String> listed=new HashSet<>();
            java.util.regex.Matcher mt=java.util.regex.Pattern.compile("(?i)(?<![0-9])([0-9]{1,4})\\s*G(?:B)?(?![A-Za-z])").matcher(n.getGoodsTitle());
            while(mt.find())listed.add(mt.group(1)+"GB");
            if(listed.size()==1)explicit.addAll(listed);
        }
        if(explicit.size()>1 || capacity!=null&&!explicit.isEmpty()&&!explicit.contains(capacity))
            return review(a,no,"PRICE_SPEC_CONFLICT");
        Long pid;
        if(selected!=null)pid=db.queryForObject("SELECT product_id FROM storage_card_seller_mapping WHERE account_id=? AND item_id=? AND sold_spec=?",Long.class,a.getId(),n.getItemId(),selected);
        else {
            // A configured multi-SKU listing with unknown details must not silently change brand.
            if(!keys.isEmpty() || capacity==null || !standalone(n.getGoodsTitle()))return review(a,no,"CHECK_PRODUCT_SPEC");
            List<Long> ids=db.queryForList("SELECT id FROM storage_card_product WHERE product_name='闪迪内存卡' AND specification=? AND status=1 AND delete_status=0",Long.class,capacity);
            if(ids.size()!=1)return review(a,no,"CHECK_PRODUCT_SPEC");
            pid=ids.get(0);
        }
        StorageCardProduct p=products.selectById(pid);PlatformMerchant m=merchants.selectById(a.getPlatformMerchantId());
        if(p==null||!Boolean.TRUE.equals(p.getStatus())||p.getDefaultCost()==null||m.getFeeRate()==null||
                p.getModifyTime()!=null&&p.getModifyTime().isAfter(paid)||m.getModifyTime()!=null&&m.getModifyTime().isAfter(paid))return review(a,no,"CHECK_COST_RATE");
        if(capacity!=null&&!capacity.equalsIgnoreCase(p.getSpecification()))return review(a,no,"PRICE_SPEC_CONFLICT");
        if(db.queryForObject("SELECT COUNT(*) FROM storage_card_order WHERE platform_merchant_id=? AND business_date=? AND sales_amount=? AND (external_order_no IS NULL OR TRIM(external_order_no)='') AND delete_status=0",Integer.class,m.getId(),paid.toLocalDate(),amount)>0)return review(a,no,"POSSIBLE_MANUAL_SALE");
        List<Map<String,Object>> actor=m.getOwnerUserId()==null?db.queryForList("SELECT id,username FROM sys_user WHERE username='chen' AND status=1 AND delete_status=0"):db.queryForList("SELECT id,username FROM sys_user WHERE id=? AND status=1 AND delete_status=0",m.getOwnerUserId());
        if(actor.size()!=1 || (m.getOwnerUserId()==null && !"chen".equals(actor.get(0).get("username"))))return review(a,no,"CHECK_COMMISSION_OWNER");
        StorageCardOrder saved=ledger.createMappedSale(m,no,n.getReceiverName(),n.getReceiverMobile(),n.getReceiverAddress(),amount,p,qty,paid.toLocalDate(),((Number)actor.get(0).get("id")).longValue(),actor.get(0).get("username").toString());
        db.update("INSERT INTO storage_card_sync_receipt(account_id,external_no,ledger_id,paid_at,quantity,gross,buyer_freight,capacity) VALUES(?,?,?,?,?,?,?,?)",a.getId(),no,saved.getId(),java.sql.Timestamp.valueOf(paid),qty,amount,n.getShippingFee(),p.getSpecification());
        shipping(a,no,saved.getId(),raw);
        return true;
    }
}
