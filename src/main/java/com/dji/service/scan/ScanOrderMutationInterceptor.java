package com.dji.service.scan;

import com.dji.config.ScanWorkbenchProperties;
import com.dji.entity.Equipment;
import com.dji.entity.RentalOrder;
import lombok.RequiredArgsConstructor;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.update.Update;
import net.sf.jsqlparser.statement.delete.Delete;
import net.sf.jsqlparser.schema.Table;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.cache.CacheKey;
import org.apache.ibatis.mapping.*;
import org.apache.ibatis.plugin.*;
import org.apache.ibatis.scripting.defaults.DefaultParameterHandler;
import org.apache.ibatis.session.*;
import org.springframework.stereotype.Component;
import java.sql.*;
import java.util.*;

/**
 * Narrow persistence boundary for legacy paths (wrappers, batch jobs, ingest, SF, schedule, links).
 * Read locks are checked AFTER acquiring the existing equipment/order locks. UPDATE/DELETE first lock
 * exactly their WHERE rows on the same connection, then use a current read of the reservation.
 * Autocommit writers get a short local transaction; externally-managed transactions are never committed here.
 * No SQL is skipped silently, and no unrelated table/service is changed.
 */
@Component
@RequiredArgsConstructor
@Intercepts({
    @Signature(type=Executor.class,method="query",args={MappedStatement.class,Object.class,RowBounds.class,ResultHandler.class}),
    @Signature(type=Executor.class,method="query",args={MappedStatement.class,Object.class,RowBounds.class,ResultHandler.class,CacheKey.class,BoundSql.class}),
    @Signature(type=Executor.class,method="update",args={MappedStatement.class,Object.class})
})
public class ScanOrderMutationInterceptor implements Interceptor {
    private final ScanWorkbenchProperties properties;

    @Override public Object intercept(Invocation invocation) throws Throwable {
        if(!properties.guardEnabled()) return invocation.proceed();
        MappedStatement ms=(MappedStatement)invocation.getArgs()[0];
        Object parameter=invocation.getArgs()[1];
        BoundSql bound=invocation.getArgs().length==6 ? (BoundSql)invocation.getArgs()[5] : ms.getBoundSql(parameter);
        String sql=bound.getSql();String upper=sql.toUpperCase(Locale.ROOT);
        Executor executor=(Executor)invocation.getTarget();
        if("query".equals(invocation.getMethod().getName())) {
            Object result=invocation.proceed();
            if(upper.contains("FOR UPDATE") && result instanceof List) {
                for(Object value:(List<?>)result) {
                    if(value instanceof RentalOrder) assertAvailable(executor.getTransaction().getConnection(),"rental_order",((RentalOrder)value).getId());
                    else if(value instanceof Equipment) assertAvailable(executor.getTransaction().getConnection(),"eq_equipment",((Equipment)value).getId());
                }
            }
            return result;
        }
        if(ms.getSqlCommandType()!=SqlCommandType.UPDATE && ms.getSqlCommandType()!=SqlCommandType.DELETE) return invocation.proceed();
        // Fast path for unrelated tables. Parser validates the actual target before any guarding query.
        if(!upper.contains("RENTAL_ORDER") && !upper.contains("EQ_EQUIPMENT"))return invocation.proceed();
        Statement parsed=CCJSqlParserUtil.parse(sql);Table table;String where;
        if(parsed instanceof Update) {
            Update update=(Update)parsed;table=update.getTable();where=update.getWhere()==null?null:update.getWhere().toString();

        } else if(parsed instanceof Delete) {Delete d=(Delete)parsed;table=d.getTable();where=d.getWhere()==null?null:d.getWhere().toString();}
        else return invocation.proceed();
        String name=table.getName().replace("`","").toLowerCase(Locale.ROOT);
        if(!"rental_order".equals(name) && !"eq_equipment".equals(name))return invocation.proceed();
        if(parsed instanceof Update && ((Update)parsed).getJoins()!=null && !((Update)parsed).getJoins().isEmpty())
            throw new IllegalStateException("扫码写入保护暂不支持多表更新");
        if(where==null)throw new IllegalStateException("扫码写入保护要求明确更新条件");
        Connection connection=executor.getTransaction().getConnection();
        boolean localTransaction=connection.getAutoCommit();
        if(localTransaction)connection.setAutoCommit(false);
        try {
            String select="SELECT id FROM "+table+" WHERE "+where+" ORDER BY id FOR UPDATE";
            int whereCount=parameterCount(where);List<ParameterMapping> all=bound.getParameterMappings();
            if(whereCount>all.size())throw new IllegalStateException("扫码保护SQL参数不匹配");
            BoundSql query=new BoundSql(ms.getConfiguration(),select,all.subList(all.size()-whereCount,all.size()),parameter);
            for(ParameterMapping mapping:query.getParameterMappings()) {
                if(bound.hasAdditionalParameter(mapping.getProperty()))query.setAdditionalParameter(mapping.getProperty(),bound.getAdditionalParameter(mapping.getProperty()));
            }
            try(PreparedStatement statement=connection.prepareStatement(select)) {
                new DefaultParameterHandler(ms,parameter,query).setParameters(statement);
                try(ResultSet rows=statement.executeQuery()) {while(rows.next())assertAvailable(connection,name,rows.getLong(1));}
            }
            Object result=invocation.proceed();
            if(localTransaction)connection.commit();
            return result;
        } catch(Throwable ex) {if(localTransaction)connection.rollback();throw ex;}
        finally {if(localTransaction)connection.setAutoCommit(true);}
    }

    public static void assertAvailable(Connection connection,String table,Long id) throws SQLException {
        if(id==null)return;
        String column="eq_equipment".equals(table)?"active_equipment_id":"active_order_id";
        try(PreparedStatement statement=connection.prepareStatement("SELECT request_id,order_id,action,status,created_at FROM scan_action_journal WHERE "+column+"=? FOR UPDATE")) {
            statement.setLong(1,id);
            try(ResultSet active=statement.executeQuery()) {
                if(active.next() && !("PROCESSING".equals(active.getString("status"))
                        && ScanMutationContext.owns(active.getString("request_id"),active.getLong("order_id")))) {
                    Long originalId=active.getLong("order_id");
                    boolean visible=canViewBlockingOrder(connection,originalId);
                    String requestId=visible?active.getString("request_id"):null;
                    throw new ScanOperationBusyException("订单或设备存在待核对操作，请先查询"+(visible?" requestId="+requestId:"原请求"),
                            requestId,visible && active.getTimestamp("created_at")!=null?active.getTimestamp("created_at").toLocalDateTime():null,
                            visible?originalId:null,visible?active.getString("action"):null);
                }
            }
        }
    }
    private static boolean canViewBlockingOrder(Connection connection,Long orderId) throws SQLException {
        if(!com.dji.security.SecurityUtils.hasPermission("rental-order:query"))return false;
        try(PreparedStatement statement=connection.prepareStatement("SELECT status,create_user,delete_status FROM rental_order WHERE id=?")) {
            statement.setLong(1,orderId);
            try(ResultSet row=statement.executeQuery()) {
                if(!row.next() || row.getBoolean("delete_status"))return false;
                RentalOrder order=new RentalOrder();order.setId(orderId);order.setStatus(row.getString("status"));
                long owner=row.getLong("create_user");order.setCreateUser(row.wasNull()?null:owner);
                return com.dji.security.DataScope.canViewOrder(order);
            }
        }
    }
    /** Counts only bind markers, not question marks inside SQL literals. */
    private static int parameterCount(String sql) {
        int count=0;char quote=0;
        for(int i=0;i<sql.length();i++) {char c=sql.charAt(i);
            if(quote!=0) {if(c=='\\')i++;else if(c==quote) {if(i+1<sql.length() && sql.charAt(i+1)==quote)i++;else quote=0;}}
            else if(c=='\'' || c=='"' || c=='`')quote=c;else if(c=='?')count++;
        }return count;
    }
    @Override public Object plugin(Object target) {return Plugin.wrap(target,this);}
    @Override public void setProperties(Properties properties) {}
}
