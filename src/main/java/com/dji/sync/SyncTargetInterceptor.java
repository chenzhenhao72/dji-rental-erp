package com.dji.sync;

import com.dji.entity.BasePojo;
import com.baomidou.mybatisplus.annotation.TableName;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.mapping.*;
import org.apache.ibatis.plugin.*;
import org.apache.ibatis.reflection.*;
import org.apache.ibatis.scripting.defaults.DefaultParameterHandler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.update.Update;
import net.sf.jsqlparser.statement.delete.Delete;
import java.sql.*;
import java.util.*;

/** Opt-in target isolation. No sync columns are referenced when disabled. */
@Component
@org.springframework.context.annotation.DependsOn("syncTargetSchemaCheck")
@Intercepts({
 @Signature(type=StatementHandler.class,method="prepare",args={Connection.class,Integer.class}),
 @Signature(type=Executor.class,method="query",args={MappedStatement.class,Object.class,org.apache.ibatis.session.RowBounds.class,org.apache.ibatis.session.ResultHandler.class}),
 @Signature(type=Executor.class,method="query",args={MappedStatement.class,Object.class,org.apache.ibatis.session.RowBounds.class,org.apache.ibatis.session.ResultHandler.class,org.apache.ibatis.cache.CacheKey.class,BoundSql.class})
})
public class SyncTargetInterceptor implements Interceptor {
    static final Set<String> TABLES=Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
        "rental_order","cash_flow","eq_category","eq_equipment","eq_accessory","eq_accessory_category","eq_equipment_sale")));
    static final Set<String> OPERATIONAL_TABLES=Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
        "rental_order","cash_flow","eq_equipment","eq_accessory","eq_equipment_sale")));
    private final boolean enabled;
    private final SyncTargetSqlFilter filter=new SyncTargetSqlFilter();
    public SyncTargetInterceptor(@Value("${cross-site-sync.target.enabled:false}") boolean enabled) { this.enabled=enabled; }
    @Override public Object intercept(Invocation call) throws Throwable {
        if(!enabled) return call.proceed();
        if(call.getTarget() instanceof StatementHandler) {
            StatementHandler handler=com.baomidou.mybatisplus.core.toolkit.PluginUtils.realTarget(call.getTarget());
            BoundSql bound=handler.getBoundSql(); String sql=bound.getSql();
            MappedStatement ms=(MappedStatement)SystemMetaObject.forObject(handler).getValue("delegate.mappedStatement");
            if(ms.getSqlCommandType()==SqlCommandType.UPDATE || ms.getSqlCommandType()==SqlCommandType.DELETE) {
                if(touchesTable(sql,TABLES)) guardWrite((Connection)call.getArgs()[0],ms,bound);
            }
            return call.proceed();
        }
        if(SyncTargetContext.isOperational()) {
            MappedStatement ms=(MappedStatement)call.getArgs()[0];
            BoundSql before=call.getArgs().length==6?(BoundSql)call.getArgs()[5]:ms.getBoundSql(call.getArgs()[1]);
            String sql=before.getSql();
            BoundSql next=new BoundSql(ms.getConfiguration(),touchesTable(sql,OPERATIONAL_TABLES)?filter.filter(sql):sql,before.getParameterMappings(),before.getParameterObject());
            copyExtra(before,next);
            if(call.getArgs().length==6) {
                call.getArgs()[5]=next;
                call.getArgs()[4]=((Executor)call.getTarget()).createCacheKey(ms,call.getArgs()[1],(org.apache.ibatis.session.RowBounds)call.getArgs()[2],next);
            } else call.getArgs()[0]=withSql(ms,next);
        }
        Object result=call.proceed();
        if(result instanceof List) annotate((Executor)call.getTarget(),(MappedStatement)call.getArgs()[0],(List<?>)result);
        return result;
    }
    /** Only opted-in business tables require rewriting; unrelated SQL keeps its vendor dialect. */
    private static boolean touchesTable(String sql,Set<String> tables) {
        for(String table:tables) if(java.util.regex.Pattern.compile("(?i)(?<![\\w])"+table+"(?![\\w])").matcher(sql).find()) return true;
        return false;
    }
    private static void copyExtra(BoundSql source,BoundSql target) {
        @SuppressWarnings("unchecked") Map<String,Object> extra=(Map<String,Object>)SystemMetaObject.forObject(source).getValue("additionalParameters");
        for(Map.Entry<String,Object> e:extra.entrySet())target.setAdditionalParameter(e.getKey(),e.getValue());
    }
    private static MappedStatement withSql(MappedStatement source,BoundSql sql) {
        return new MappedStatement.Builder(source.getConfiguration(),source.getId(),parameter->sql,source.getSqlCommandType())
            .resource(source.getResource()).parameterMap(source.getParameterMap()).resultMaps(source.getResultMaps())
            .fetchSize(source.getFetchSize()).timeout(source.getTimeout()).statementType(source.getStatementType())
            .resultSetType(source.getResultSetType()).cache(source.getCache()).flushCacheRequired(source.isFlushCacheRequired())
            .useCache(source.isUseCache()).resultOrdered(source.isResultOrdered()).lang(source.getLang()).databaseId(source.getDatabaseId()).build();
    }
    private void guardWrite(Connection c,MappedStatement ms,BoundSql bound) throws Exception {
        Statement parsed=CCJSqlParserUtil.parse(bound.getSql());
        String table; String where; net.sf.jsqlparser.schema.Table named;
        if(parsed instanceof Update) {Update u=(Update)parsed;named=u.getTable();table=named.getName();where=u.getWhere()==null?"1=1":u.getWhere().toString();}
        else if(parsed instanceof Delete) {Delete d=(Delete)parsed;named=d.getTable();table=named.getName();where=d.getWhere()==null?"1=1":d.getWhere().toString();}
        else throw new IllegalStateException("同步目标写入语句需核对");
        table=table.replace("`", "").toLowerCase(Locale.ROOT);
        if(!TABLES.contains(table)) return;
        String qualifier=named.getAlias()==null?named.getName():named.getAlias().getName();
        String sourceColumn=qualifier+".sync_source";
        int parameters=countParameters(where); List<ParameterMapping> mappings=bound.getParameterMappings();
        BoundSql check=new BoundSql(ms.getConfiguration(),"SELECT "+qualifier+".id FROM "+named+" WHERE ("+where+") AND "+sourceColumn+" IS NOT NULL AND "+sourceColumn+"<>'' LIMIT 1 FOR UPDATE",
            mappings.subList(mappings.size()-parameters,mappings.size()),bound.getParameterObject());
        @SuppressWarnings("unchecked") Map<String,Object> extra=(Map<String,Object>)SystemMetaObject.forObject(bound).getValue("additionalParameters");
        for(Map.Entry<String,Object> e:extra.entrySet()) check.setAdditionalParameter(e.getKey(),e.getValue());
        try(PreparedStatement s=c.prepareStatement(check.getSql())) {
            new DefaultParameterHandler(ms,bound.getParameterObject(),check).setParameters(s);
            try(ResultSet rows=s.executeQuery()) {if(rows.next()) throw new IllegalStateException("同步记录为只读，仅由同步任务更新");}
        }
        // Atomic predicate also protects nontransactional callers from a concurrent sync.
        String guarded="("+where+") AND ("+sourceColumn+" IS NULL OR "+sourceColumn+"='')";
        if(parsed instanceof Update) ((Update)parsed).setWhere(CCJSqlParserUtil.parseCondExpression(guarded));
        else ((Delete)parsed).setWhere(CCJSqlParserUtil.parseCondExpression(guarded));
        SystemMetaObject.forObject(bound).setValue("sql",parsed.toString());
    }
    private static int countParameters(String text) {
        int n=0; char quoted=0;
        for(int i=0;i<text.length();i++) {char c=text.charAt(i);if(quoted!=0){if(c==quoted){if(i+1<text.length()&&text.charAt(i+1)==quoted)i++;else quoted=0;}else if(c=='\\')i++;}
            else if(c=='\'' || c=='"' || c=='`')quoted=c; else if(c=='?')n++;}
        return n;
    }
    private void annotate(Executor executor,MappedStatement ms,List<?> results) throws SQLException {
        Map<String,List<BasePojo>> grouped=new LinkedHashMap<>();
        for(Object value:results) {
            if(!(value instanceof BasePojo)) continue;
            BasePojo row=(BasePojo)value; TableName named=value.getClass().getAnnotation(TableName.class);
            String table=named==null?null:named.value();
            if(table==null && ms.getId().contains("CashFlowRepository")) table="cash_flow";
            if(!TABLES.contains(table)||row.getId()==null) continue;
            row.setSyncReadOnly(false);row.setSyncSource(null);
            grouped.computeIfAbsent(table,k->new ArrayList<>()).add(row);
        }
        for(Map.Entry<String,List<BasePojo>> group:grouped.entrySet()) {
            Map<Long,List<BasePojo>> byId=new LinkedHashMap<>();for(BasePojo x:group.getValue())byId.computeIfAbsent(x.getId(),k->new ArrayList<>()).add(x);
            List<Long> ids=new ArrayList<>(byId.keySet());
            for(int offset=0;offset<ids.size();offset+=500) {
                List<Long> chunk=ids.subList(offset,Math.min(offset+500,ids.size()));
                String placeholders=String.join(",",Collections.nCopies(chunk.size(),"?"));
                try(PreparedStatement s=executor.getTransaction().getConnection().prepareStatement("SELECT id,sync_source"+("eq_equipment_sale".equals(group.getKey())?",sync_payload_json":"")+" FROM `"+group.getKey()+"` WHERE id IN ("+placeholders+")")) {
                    for(int i=0;i<chunk.size();i++)s.setLong(i+1,chunk.get(i));
                    try(ResultSet rows=s.executeQuery()) {while(rows.next()) {String source=rows.getString(2);for(BasePojo row:byId.get(rows.getLong(1))) {row.setSyncSource(source);row.setSyncReadOnly(source!=null&&!source.isEmpty());
                        if(row instanceof com.dji.entity.EquipmentSale && source!=null&&!source.isEmpty()) {
                            populateSaleNames((com.dji.entity.EquipmentSale)row,rows.getString(3));
                        }}}}
                }
            }
        }
    }
    private static void populateSaleNames(com.dji.entity.EquipmentSale sale,String payload) {
        if(payload==null) return;
        try {
            com.fasterxml.jackson.databind.JsonNode json=new com.fasterxml.jackson.databind.ObjectMapper().readTree(payload);
            sale.setSyncSoldByName(json.path("source_sold_by_name").asText(null));
            sale.setSyncSettledByName(json.path("source_settled_by_name").asText(null));
        } catch(java.io.IOException badHistoricalPayload) {
            // Legacy corrupt optional actor snapshots must not impersonate a local account.
            sale.setSyncSoldByName(null);sale.setSyncSettledByName(null);
        }
    }
    @Override public Object plugin(Object target) {return Plugin.wrap(target,this);}
}
