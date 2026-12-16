package com.dji.service;

import com.dji.common.dto.SyncedOrderEditRequest;
import com.dji.entity.*;
import com.dji.exception.SyncedOrderVersionException;
import com.dji.repository.AuditLogRepository;
import com.dji.security.*;
import com.dji.sync.SyncOrderSnapshot;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

/** Isolated accounting correction: no calls to normal order, inventory or integration services. */
@Service
public class SyncedOrderEditService {
    public static final List<String> PERMISSIONS=Collections.unmodifiableList(Arrays.asList("rental-order:query","rental-order:update","equipment:list","category:list","logistics-company:list","platform:list","deposit-platform:list"));
    private static final Set<String> TEXT=set("orderNo customerName userNickname customerMobile customerIdCard customerAddress depositType depositStatus niuniuDepositNo trackingNoSend trackingNoReturn remark coverImageUrl sourceShopName xianyuBuyerNick sendVoucher receiveVoucher extraFiles promoterName pickupMethod status");
    private static final Set<String> MONEY=set("totalRentalFee accessoryFee sendCost depositAmount");
    private static final Set<String> RATES=set("platformFeeRate depositFeeRate promoterMarkupRate promoterCommissionRate");
    private static final Set<String> IDS=set("equipmentId platformId platformMerchantId depositPlatformId depositPlatformMerchantId logisticsCompanyId");
    private static final Set<String> DAYS=set("sendEstimateDays returnEstimateDays");
    private static final Set<String> DATES=set("startDate endDate");
    private static final Set<String> TIMES=set("sendTime returnTime");
    private static final Set<String> STATES=set("PENDING CONFIRMED SHIPPED DELIVERED RETURNING SENT COMPLETED CANCELLED");
    private final JdbcTemplate jdbc;private final OrderProfitCalculator calculator;private final AuditLogRepository audits;
    private final boolean targetEnabled,editEnabled;private final String source;
    public SyncedOrderEditService(JdbcTemplate jdbc,OrderProfitCalculator calculator,AuditLogRepository audits,
            @Value("${cross-site-sync.target.enabled:false}") boolean targetEnabled,
            @Value("${cross-site-sync.target.order-edit-enabled:false}") boolean editEnabled,
            @Value("${cross-site-sync.target.source-name:hao}") String source){this.jdbc=jdbc;this.calculator=calculator;this.audits=audits;this.targetEnabled=targetEnabled;this.editEnabled=editEnabled;this.source=source;}
    private static Set<String> set(String s){return new HashSet<>(Arrays.asList(s.split(" ")));}
    public static boolean permitted(){return SecurityUtils.getCurrentUserId()!=null&&PERMISSIONS.stream().allMatch(SecurityUtils::hasPermission);}
    public static boolean withinScope(Map<String,Object> row){RentalOrder o=new RentalOrder();o.setCreateUser(id(row.get("create_user")));o.setStatus((String)row.get("status"));return DataScope.canViewOrder(o)&&(!"COMPLETED".equals(o.getStatus())||SecurityUtils.isAdmin());}
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> edit(Long orderId,SyncedOrderEditRequest request){
        if(!targetEnabled||!editEnabled||!permitted())throw new IllegalStateException("当前账号未开放同步订单本地编辑");
        if(orderId==null||request==null||request.getRecordVersion()==null||request.getFields()==null||request.getFields().isEmpty()||request.getFields().size()>60)throw new IllegalArgumentException("请提交编辑版本及业务字段");
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM rental_order WHERE id=? AND delete_status=0 FOR UPDATE",orderId);
        if(rows.size()!=1)throw new IllegalStateException("订单不存在");
        Map<String,Object> before=SyncOrderSnapshot.lowerKeys(rows.get(0));
        if(!source.equals(before.get("sync_source"))||before.get("sync_source_id")==null)throw new IllegalStateException("该订单不是当前来源的同步记录");
        if(!withinScope(before))throw new IllegalStateException("无订单编辑权限，已完成订单仅管理员可编辑");
        if(!SyncOrderSnapshot.version(before).equals(request.getRecordVersion()))throw new SyncedOrderVersionException();
        if(!SyncOrderSnapshot.approved(before))throw new IllegalStateException("记录存在未经审计的变化，请先核对同步记录");
        Map<String,Object> updates=new LinkedHashMap<>();
        for(Map.Entry<String,Object> e:request.getFields().entrySet())updates.put(column(e.getKey()),validated(e.getKey(),e.getValue()));
        Map<String,Object> finalRow=new TreeMap<>(before);finalRow.putAll(updates);
        LocalDate start=date(finalRow.get("start_date")),end=date(finalRow.get("end_date"));
        if(start==null||end==null||end.isBefore(start))throw new IllegalArgumentException("请填写有效的租期开始及结束日期");
        updates.put("rental_days",Math.toIntExact(java.time.temporal.ChronoUnit.DAYS.between(start,end)+1));
        if(updates.containsKey("equipment_id")){
            Long device=id(updates.get("equipment_id"));Map<String,Object> eq=device==null?null:one("SELECT sn,name FROM eq_equipment WHERE id=? AND delete_status=0",device);
            updates.put("equipment_sn",eq==null?null:eq.get("sn"));updates.put("equipment_name",eq==null?null:eq.get("name"));
        }
        reference(updates,finalRow,"platform","platform_id","platform_name",null);
        reference(updates,finalRow,"deposit_platform","deposit_platform_id","deposit_platform_name",null);
        reference(updates,finalRow,"logistics_company","logistics_company_id","logistics_company_name",null);
        reference(updates,finalRow,"platform_merchant","platform_merchant_id","platform_merchant_name","platform_id");
        reference(updates,finalRow,"deposit_platform_merchant","deposit_platform_merchant_id","deposit_platform_merchant_name","deposit_platform_id");
        if(!STATES.contains(String.valueOf(finalRow.get("status"))))throw new IllegalArgumentException("订单状态无效");
        if("COMPLETED".equals(finalRow.get("status"))&&!SecurityUtils.isAdmin())throw new IllegalStateException("已完成订单仅管理员可编辑");
        if(updates.containsKey("status")&&!Objects.equals(before.get("status"),finalRow.get("status")))updates.put("cancelled_at","CANCELLED".equals(finalRow.get("status"))?LocalDateTime.now(ZoneId.of("Asia/Shanghai")):null);
        if(updates.containsKey("order_no")){Object no=updates.get("order_no");if(no==null||no.toString().trim().isEmpty())throw new IllegalArgumentException("订单号不能为空");if(jdbc.queryForObject("SELECT COUNT(*) FROM rental_order WHERE order_no=? AND id<>? AND delete_status=0",Integer.class,no,orderId)>0)throw new IllegalArgumentException("订单号已存在");}
        List<Long> chen=jdbc.queryForList("SELECT id FROM sys_user WHERE username='chen' AND delete_status=0",Long.class);
        if(chen.size()!=1)throw new IllegalStateException("财务归属 chen 缺失或重复，请核对账号");
        for(String c:Arrays.asList("income_user_id","express_user_id","software_fee_user_id","deposit_fee_user_id","promoter_commission_user_id"))updates.put(c,chen.get(0));
        finalRow.putAll(updates); RentalOrder amounts=new RentalOrder();amounts.setTotalRentalFee(decimal(finalRow.get("total_rental_fee")));amounts.setAccessoryFee(decimal(finalRow.get("accessory_fee")));amounts.setSendCost(decimal(finalRow.get("send_cost")));amounts.setPlatformFeeRate(decimal(finalRow.get("platform_fee_rate")));amounts.setDepositFeeRate(decimal(finalRow.get("deposit_fee_rate")));amounts.setPromoterCommissionRate(decimal(finalRow.get("promoter_commission_rate")));
        // Preserve a historical absolute commission unless revenue/rate was changed.
        if(!updates.containsKey("total_rental_fee")&&!updates.containsKey("accessory_fee")&&!updates.containsKey("promoter_commission_rate"))amounts.setPromoterCommission(decimal(finalRow.get("promoter_commission")));
        calculator.fill(amounts);
        updates.put("platform_fee_rate",amounts.getPlatformFeeRate());updates.put("deposit_fee_rate",amounts.getDepositFeeRate());updates.put("order_profit",amounts.getOrderProfit());updates.put("niuniu_cost",amounts.getNiuniuCost());updates.put("cash_cost",amounts.getCashCost());updates.put("promoter_commission",amounts.getPromoterCommission());
        updates.put("modify_user",SecurityUtils.getCurrentUserId());updates.put("modify_time",LocalDateTime.now(ZoneId.of("Asia/Shanghai")));
        write(orderId,updates);
        Map<String,Object> saved=SyncOrderSnapshot.lowerKeys(jdbc.queryForMap("SELECT * FROM rental_order WHERE id=?",orderId));
        Map<String,Object> payload=SyncOrderSnapshot.payload(before);Map<String,Object> previous=payload.get("_local_edit") instanceof Map?(Map<String,Object>)payload.get("_local_edit"):Collections.emptyMap();
        List<String> keys=SyncOrderSnapshot.projectionKeys(saved);String proof=SyncOrderSnapshot.projectionHash(saved,keys);
        Map<String,Object> edit=new TreeMap<>();edit.put("base_source_hash",before.get("sync_payload_hash"));edit.put("source",before.get("sync_source"));edit.put("source_id",String.valueOf(before.get("sync_source_id")));edit.put("revision",previous.get("revision") instanceof Number?((Number)previous.get("revision")).longValue()+1:1);edit.put("projection_keys",keys);edit.put("projection_hash",proof);edit.put("operator_id",SecurityUtils.getCurrentUserId());edit.put("edited_at",updates.get("modify_time"));
        payload.put("_local_edit",edit);
        jdbc.update("UPDATE rental_order SET sync_payload_json=?,sync_target_projection_hash=?,modify_time=? WHERE id=?",SyncOrderSnapshot.json(payload),proof,saved.get("modify_time"),orderId);
        saved=SyncOrderSnapshot.lowerKeys(jdbc.queryForMap("SELECT * FROM rental_order WHERE id=?",orderId));
        Map<String,Object> detail=new TreeMap<>();detail.put("before",before);detail.put("after",saved);detail.put("operation","synced-local-edit");
        AuditLog audit=new AuditLog();audit.setModule("租赁订单");audit.setAction("同步记录本地编辑");audit.setTarget(String.valueOf(orderId));audit.setOperatorName(SecurityUtils.getCurrentUser().getName());audit.setCreateUser(SecurityUtils.getCurrentUserId());audit.setModifyUser(SecurityUtils.getCurrentUserId());audit.setCreateTime((LocalDateTime)updates.get("modify_time"));audit.setModifyTime(audit.getCreateTime());audit.setDeleteStatus(false);audit.setDetail(SyncOrderSnapshot.json(detail));
        if(audits.insert(audit)!=1)throw new IllegalStateException("修改审计保存失败");
        Map<String,Object> result=new LinkedHashMap<>();result.put("id",String.valueOf(orderId));result.put("recordVersion",SyncOrderSnapshot.version(saved));return result;
    }
    private void write(Long id,Map<String,Object> values){List<Object> args=new ArrayList<>(values.values());args.add(id);int changed=jdbc.update("UPDATE rental_order SET "+String.join(",",values.keySet().stream().map(k->"`"+k+"`=?").toArray(String[]::new))+" WHERE id=?",args.toArray());if(changed!=1)throw new SyncedOrderVersionException();}
    private Map<String,Object> one(String sql,Object id){List<Map<String,Object>> list=jdbc.queryForList(sql,id);if(list.size()!=1)throw new IllegalArgumentException("关联档案不存在或已删除");return SyncOrderSnapshot.lowerKeys(list.get(0));}
    private void reference(Map<String,Object> updates,Map<String,Object> all,String table,String idKey,String nameKey,String parent){
        if(!updates.containsKey(idKey)&&(parent==null||!updates.containsKey(parent)))return;
        Long value=id(all.get(idKey));Map<String,Object> row=value==null?null:one("SELECT * FROM `"+table+"` WHERE id=? AND delete_status=0",value);
        if(row!=null&&parent!=null&&!Objects.equals(id(row.get(parent)),id(all.get(parent))))throw new IllegalArgumentException("商户与平台不匹配");updates.put(nameKey,row==null?null:row.get("name"));
    }
    private static String column(String key){if(!(TEXT.contains(key)||MONEY.contains(key)||RATES.contains(key)||IDS.contains(key)||DAYS.contains(key)||DATES.contains(key)||TIMES.contains(key)))throw new IllegalArgumentException("不支持的编辑字段："+key);return key.replaceAll("([a-z0-9])([A-Z])","$1_$2").toLowerCase(Locale.ROOT);}
    private static Object validated(String key,Object v){
        if(v==null){if(Arrays.asList("startDate","endDate","status","totalRentalFee","orderNo").contains(key))throw new IllegalArgumentException(key+"为必填项");return null;}
        try{
            if(IDS.contains(key))return id(v);
            if(MONEY.contains(key)||RATES.contains(key)){BigDecimal n=new BigDecimal(String.valueOf(v));int scale=RATES.contains(key)?4:2;
                // Legacy persisted money is DECIMAL(10,2), rates DECIMAL(10,4).
                // Reject meaningful excess digits before calculating any derived profit.
                if(n.signum()<0||n.stripTrailingZeros().scale()>scale||n.compareTo(RATES.contains(key)?BigDecimal.ONE:new BigDecimal("99999999.99"))>0)throw new IllegalArgumentException();return n;}
            if(DAYS.contains(key)){int n=Integer.parseInt(String.valueOf(v));if(n<0||n>365)throw new IllegalArgumentException();return n;}
            if(DATES.contains(key))return LocalDate.parse(String.valueOf(v));
            if(TIMES.contains(key))return LocalDateTime.parse(String.valueOf(v).replace(' ','T'));
            if(!(v instanceof String)||((String)v).length()>(Arrays.asList("sendVoucher","receiveVoucher","extraFiles").contains(key)?20000:"remark".equals(key)?10000:"customerAddress".equals(key)?2000:500))throw new IllegalArgumentException();
            if("pickupMethod".equals(key)&&!Arrays.asList("EXPRESS","SELF").contains(v))throw new IllegalArgumentException();return v;
        }catch(RuntimeException bad){throw new IllegalArgumentException("字段值无效："+key+(MONEY.contains(key)?"（金额最多保留2位小数）":RATES.contains(key)?"（费率须为0至1，最多保留4位小数）":""));}
    }
    private static Long id(Object v){return v==null?null:Long.valueOf(String.valueOf(v));}
    private static BigDecimal decimal(Object v){return v==null?BigDecimal.ZERO:new BigDecimal(String.valueOf(v));}
    private static LocalDate date(Object v){return v==null?null:v instanceof java.sql.Date?((java.sql.Date)v).toLocalDate():LocalDate.parse(String.valueOf(v));}
}
