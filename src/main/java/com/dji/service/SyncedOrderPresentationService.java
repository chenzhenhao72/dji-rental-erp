package com.dji.service;

import com.dji.entity.RentalOrder;
import com.dji.sync.SyncOrderSnapshot;
import com.dji.security.DataScope;
import org.springframework.beans.BeanWrapper;
import org.springframework.beans.BeanWrapperImpl;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;
import java.util.stream.Collectors;

/** Archive joins are deliberately independent of recommendation/available inventory. */
@Service
public class SyncedOrderPresentationService {
    private final JdbcTemplate jdbc;private final boolean enabled,editEnabled;private final String source;
    public SyncedOrderPresentationService(JdbcTemplate jdbc,@Value("${cross-site-sync.target.enabled:false}") boolean enabled,
        @Value("${cross-site-sync.target.order-edit-enabled:false}") boolean editEnabled,@Value("${cross-site-sync.target.source-name:hao}") String source){this.jdbc=jdbc;this.enabled=enabled;this.editEnabled=editEnabled;this.source=source;}
    public void decorate(List<RentalOrder> orders){
        if(orders==null||orders.isEmpty())return;
        orders.forEach(o->{o.setEquipmentCategoryImageUrl(null);o.setSyncEditAllowed(false);o.setRecordVersion(null);});
        if(!enabled){attachImages(orders);return;} // New-site databases are not required to have sync metadata.
        Map<Long,Map<String,Object>> rows=new HashMap<>();
        List<Long> ids=orders.stream().map(RentalOrder::getId).filter(Objects::nonNull).distinct().collect(Collectors.toList());
        chunks(ids,chunk->{for(Map<String,Object> r:jdbc.queryForList("SELECT * FROM rental_order WHERE delete_status=0 AND id IN ("+placeholders(chunk)+")",chunk.toArray())){Map<String,Object> x=SyncOrderSnapshot.lowerKeys(r);rows.put(((Number)x.get("id")).longValue(),x);}});
        for(RentalOrder o:orders){Map<String,Object> row=rows.get(o.getId());if(row==null)continue;String origin=(String)row.get("sync_source");o.setSyncSource(origin);o.setSyncReadOnly(origin!=null&&!origin.isEmpty());
            if(source.equals(origin)&&row.get("sync_source_id")!=null){
                // A concurrent editor/sync may commit between the original MyBatis read
                // and this metadata read. Never pair old form values with a new version.
                hydrate(o,row);
                if(!DataScope.canViewOrder(o))throw new IllegalStateException("订单数据范围已变化，请刷新后重试");
                o.setRecordVersion(SyncOrderSnapshot.version(row));o.setSyncEditAllowed(editEnabled&&SyncedOrderEditService.permitted()&&SyncedOrderEditService.withinScope(row)&&SyncOrderSnapshot.approved(row));}}
        attachImages(orders);
    }
    private static void hydrate(RentalOrder order,Map<String,Object> row){
        BeanWrapper bean=new BeanWrapperImpl(order);
        row.forEach((column,raw)->{
            StringBuilder name=new StringBuilder();boolean upper=false;
            for(char c:column.toCharArray()){if(c=='_'){upper=true;continue;}name.append(upper?Character.toUpperCase(c):c);upper=false;}
            String property=name.toString();if(!bean.isWritableProperty(property))return;
            Object value=raw;Class<?> type=bean.getPropertyType(property);
            if(raw instanceof java.sql.Date&&type==java.time.LocalDate.class)value=((java.sql.Date)raw).toLocalDate();
            if(raw instanceof java.sql.Timestamp&&type==java.time.LocalDateTime.class)value=((java.sql.Timestamp)raw).toLocalDateTime();
            if(raw instanceof Number&&type==Boolean.class)value=((Number)raw).intValue()!=0;
            bean.setPropertyValue(property,value);
        });
    }
    private void attachImages(List<RentalOrder> orders){
        List<Long> equipment=orders.stream().map(RentalOrder::getEquipmentId).filter(Objects::nonNull).distinct().collect(Collectors.toList());Map<Long,String> images=new HashMap<>();
        chunks(equipment,chunk->{for(Map<String,Object> r:jdbc.queryForList("SELECT e.id,c.image FROM eq_equipment e LEFT JOIN eq_category c ON c.id=e.category_id AND c.delete_status=0 WHERE e.delete_status=0 AND e.id IN ("+placeholders(chunk)+")",chunk.toArray())){Map<String,Object> x=SyncOrderSnapshot.lowerKeys(r);images.put(((Number)x.get("id")).longValue(),(String)x.get("image"));}});
        orders.forEach(o->o.setEquipmentCategoryImageUrl(images.get(o.getEquipmentId())));
    }
    private static String placeholders(List<Long> ids){return String.join(",",Collections.nCopies(ids.size(),"?"));}
    private static void chunks(List<Long> ids,java.util.function.Consumer<List<Long>> action){for(int start=0;start<ids.size();start+=500)action.accept(ids.subList(start,Math.min(start+500,ids.size())));}
}
