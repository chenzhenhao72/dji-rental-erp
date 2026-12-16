package com.dji.service.benefit;
import com.dji.entity.XianyuSellerAccount;
import com.dji.entity.XianyuSellerOrder;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.URLDecoder;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
/** Pure source classification and payment eligibility. Never infer identity from price/nickname. */
public final class BenefitPolicy {
    public static final BigDecimal PRICE = new BigDecimal("30.000");
    private BenefitPolicy() {}
    public static List<String> normalizeProductIds(List<String> values) {
        Set<String> ids=new LinkedHashSet<>();
        if(values==null) return new ArrayList<>();
        if(values.size()>50) throw new IllegalArgumentException("权益商品最多配置50个");
        for(String raw:values) {
            if(raw==null || raw.trim().isEmpty()) continue;
            String id=raw.trim();
            if(!id.matches("[0-9]{1,30}")) {
                try {
                    URI u=URI.create(id); String host=u.getHost();
                    if(!("https".equals(u.getScheme())||"http".equals(u.getScheme())) || host==null
                            || !(host.equals("goofish.com")||host.endsWith(".goofish.com")||host.equals("2.taobao.com")) || u.getUserInfo()!=null)
                        throw new IllegalArgumentException();
                    id=null;
                    if(u.getRawQuery()!=null) for(String param:u.getRawQuery().split("&")) {
                        String[] pair=param.split("=",2);
                        if(pair.length==2 && (pair[0].equals("id")||pair[0].equals("itemId"))) {
                            String found=URLDecoder.decode(pair[1],"UTF-8");
                            if(id!=null && !id.equals(found)) throw new IllegalArgumentException();
                            id=found;
                        }
                    }
                } catch(Exception e) { throw new IllegalArgumentException("请填写完整闲鱼商品链接或数字商品ID"); }
            }
            if(id==null || !id.matches("[0-9]{1,30}")) throw new IllegalArgumentException("请填写完整闲鱼商品链接或数字商品ID");
            ids.add(id);
        }
        return new ArrayList<>(ids);
    }
    public static List<String> products(XianyuSellerAccount a) {
        if(a==null || a.getBenefitItemIdsJson()==null) return Collections.emptyList();
        try {
            String[] list=new ObjectMapper().readValue(a.getBenefitItemIdsJson(),String[].class);
            return normalizeProductIds(Arrays.asList(list));
        } catch(Exception e) { throw new IllegalStateException("权益商品配置格式异常，请核验账号配置"); }
    }
    public static boolean configured(XianyuSellerAccount a,String itemId) {
        return itemId!=null && products(a).contains(itemId);
    }
    public static boolean exceptional(String status) {
        if(status==null) return true;
        String s=status.toUpperCase(Locale.ROOT);
        return s.contains("退款")||s.contains("退货")||s.contains("关闭")||s.contains("取消")||s.contains("REFUND")||s.contains("CLOSED")||s.contains("CANCEL");
    }
    private static boolean paidTime(String time) {
        if(time==null) return false;
        try {
            if(time.matches("[0-9]{10,13}")) return Long.parseLong(time)>1000000000L;
            LocalDateTime.parse(time.trim().replace('T',' ').substring(0,19),DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));return true;
        }catch(Exception e){return false;}
    }
    public static String ineligibleReason(XianyuSellerOrder s) {
        if(s==null || Boolean.TRUE.equals(s.getDeleteStatus())) return "来源订单不存在";
        if(!"BENEFIT".equals(s.getBusinessType())) return "不是已识别的随心换权益商品";
        if(s.getRentalOrderId()!=null) return "权益订单已被转为主租赁订单，需人工核对";
        if(s.getAmount()==null || s.getAmount().signum()<=0 || !Integer.valueOf(1).equals(s.getQuantity())) return "仅支持单件且金额大于0的权益订单";
        String status=s.getOrderStatus();
        if(exceptional(status)) return "权益订单退款、关闭或状态待核验";
        if(status.contains("待付款")||status.contains("未付款")||status.contains("等待买家付款")||status.contains("WAIT_BUYER_PAY")) return "权益订单尚未付款";
        if(!paidTime(s.getOrderPaidTime())) return "缺少明确付款时间，请先刷新来源详情";
        return null;
    }
}
