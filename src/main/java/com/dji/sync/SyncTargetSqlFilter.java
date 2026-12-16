package com.dji.sync;

import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import net.sf.jsqlparser.expression.*;
import net.sf.jsqlparser.expression.operators.conditional.OrExpression;
import net.sf.jsqlparser.expression.operators.relational.*;
import net.sf.jsqlparser.schema.*;

/** Reuse the existing SQL AST walker for subqueries, unions and outer joins. */
final class SyncTargetSqlFilter extends TenantLineInnerInterceptor {
    @Override public Expression buildTableExpression(Table table, Expression where, String segment) {
        if(!SyncTargetInterceptor.OPERATIONAL_TABLES.contains(table.getName().replace("`", "").toLowerCase(java.util.Locale.ROOT))) return null;
        String alias=table.getAlias()==null?table.getName():table.getAlias().getName();
        Column source=new Column(alias+".sync_source");
        IsNullExpression absent=new IsNullExpression(); absent.setLeftExpression(source);
        EqualsTo empty=new EqualsTo(source,new StringValue(""));
        return new Parenthesis(new OrExpression(absent,empty));
    }
    String filter(String sql) { return parserSingle(sql,null); }
}
