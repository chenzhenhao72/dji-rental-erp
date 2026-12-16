package com.dji.sync;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Canonical format shared with Python's canonical_json; never use the API Long-to-string mapper here. */
public final class SyncOrderSnapshot {
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final Set<String> META=new HashSet<>(Arrays.asList("sync_source","sync_source_id","sync_payload_hash","sync_payload_json","sync_source_modified_at","sync_synced_at","sync_target_projection_hash"));
    private SyncOrderSnapshot() {}
    public static Map<String,Object> lowerKeys(Map<String,Object> row){Map<String,Object> out=new TreeMap<>();row.forEach((k,v)->out.put(k.toLowerCase(Locale.ROOT),v));return out;}
    public static List<String> projectionKeys(Map<String,Object> row){List<String> keys=new ArrayList<>(row.keySet());keys.removeAll(META);keys.remove("active_order_no");keys.remove("active_niuniu_snapshot_id");Collections.sort(keys);return keys;}
    public static String projectionHash(Map<String,Object> row,List<String> keys){Map<String,Object> p=new TreeMap<>();for(String key:keys)if(!META.contains(key))p.put(key,row.get(key));return hash(p);}
    public static String version(Map<String,Object> row){return hash(row);}
    public static String hash(Object value){try{byte[] bytes=MessageDigest.getInstance("SHA-256").digest(json(value).getBytes(StandardCharsets.UTF_8));StringBuilder b=new StringBuilder();for(byte x:bytes)b.append(String.format("%02x",x&255));return b.toString();}catch(Exception e){throw new IllegalStateException("同步版本计算失败",e);}}
    public static String json(Object value){try{return JSON.writeValueAsString(normalize(value));}catch(Exception e){throw new IllegalStateException("同步快照序列化失败",e);}}
    @SuppressWarnings("unchecked") public static Map<String,Object> payload(Map<String,Object> row){try{Object v=row.get("sync_payload_json");if(!(v instanceof String))throw new IllegalArgumentException();return JSON.readValue((String)v,Map.class);}catch(Exception e){throw new IllegalStateException("同步元数据损坏，请先核对同步记录");}}
    @SuppressWarnings("unchecked") public static boolean approved(Map<String,Object> row){try{
        Map<String,Object> p=payload(row);Object local=p.get("_local_edit");List<String> keys;
        if(local!=null){if(!(local instanceof Map))return false;Map<String,Object> edit=(Map<String,Object>)local;
            if(!Objects.equals(edit.get("base_source_hash"),row.get("sync_payload_hash"))||!Objects.equals(edit.get("source"),row.get("sync_source"))||!Objects.equals(String.valueOf(edit.get("source_id")),String.valueOf(row.get("sync_source_id")))||!(edit.get("revision") instanceof Number)||((Number)edit.get("revision")).longValue()<1)return false;
            keys=keys(edit.get("projection_keys"));if(!Objects.equals(edit.get("projection_hash"),row.get("sync_target_projection_hash")))return false;
        }else keys=keys(p.get("_target_projection_keys"));
        return !keys.isEmpty()&&Objects.equals(projectionHash(row,keys),row.get("sync_target_projection_hash"));
    }catch(RuntimeException bad){return false;}}
    private static List<String> keys(Object o){if(!(o instanceof List))throw new IllegalArgumentException();List<String> result=new ArrayList<>();for(Object x:(List<?>)o){if(!(x instanceof String))throw new IllegalArgumentException();result.add((String)x);}return result;}
    private static Object normalize(Object v){
        if(v instanceof Map){Map<String,Object> out=new TreeMap<>();((Map<?,?>)v).forEach((k,x)->out.put(String.valueOf(k),normalize(x)));return out;}
        if(v instanceof Iterable){List<Object> out=new ArrayList<>();for(Object x:(Iterable<?>)v)out.add(normalize(x));return out;}
        if(v instanceof BigDecimal)return ((BigDecimal)v).toPlainString();
        if(v instanceof Boolean)return (Boolean)v?1:0;
        if(v instanceof java.sql.Date)return ((java.sql.Date)v).toLocalDate().toString();
        LocalDateTime t=v instanceof Timestamp?((Timestamp)v).toLocalDateTime():v instanceof LocalDateTime?(LocalDateTime)v:null;
        if(t!=null){String out=t.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"));return t.getNano()==0?out:out+String.format(".%06d",t.getNano()/1000);}
        if(v instanceof java.time.LocalDate)return v.toString();return v;
    }
}
