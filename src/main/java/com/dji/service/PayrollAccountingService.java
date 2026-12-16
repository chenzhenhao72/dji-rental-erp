package com.dji.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.*;

/** Read-only recognized payroll ledger; payment proof is never a second expense. */
@Service
public class PayrollAccountingService {
    public static final String FIRST_MONTH="2026-10";
    private static final BigDecimal ZERO=new BigDecimal("0.000");
    private final JdbcTemplate jdbc;
    private java.time.Clock clock = java.time.Clock.system(java.time.ZoneId.of("Asia/Shanghai"));
    public LocalDate businessDate(){return LocalDate.now(clock);}
    public PayrollAccountingService(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public static final class Totals {
        public BigDecimal cost=ZERO,paid=ZERO,unpaid=ZERO;
        public String lastMonth;
        public boolean confirmed;
        public Long version;
    }
    private Totals totals(String month){
        Totals t=new Totals();
        String condition=month==null?"":" AND payroll_month=?";
        Object[] args=month==null?new Object[0]:new Object[]{month};
        List<Map<String,Object>> bills=jdbc.queryForList("SELECT id,payroll_month,revision,total_amount FROM payroll_month WHERE delete_status=0 AND status='CONFIRMED'"+condition,args);
        if(month!=null && bills.size()>1)throw new IllegalArgumentException("工资月份存在重复来源，请先核对");
        Set<String> seen=new HashSet<>();
        for(Map<String,Object> b:bills){String m=String.valueOf(b.get("payroll_month"));if(!seen.add(m))throw new IllegalArgumentException("工资月份存在重复来源，请先核对");t.cost=t.cost.add(decimal(b.get("total_amount")));if(t.lastMonth==null||m.compareTo(t.lastMonth)>0)t.lastMonth=m;t.version=((Number)b.get("revision")).longValue();}
        String filter=month==null?"":" AND m.payroll_month=?";
        t.paid=decimal(jdbc.queryForObject("SELECT COALESCE(SUM(p.amount),0) FROM payroll_payment p JOIN payroll_month m ON m.id=p.month_id WHERE p.delete_status=0 AND m.delete_status=0 AND m.status='CONFIRMED'"+filter,args,BigDecimal.class));
        t.unpaid=t.cost.subtract(t.paid).setScale(3);t.cost=t.cost.setScale(3);t.confirmed=!bills.isEmpty();return t;
    }
    public Totals totals(){return totals(null);}
    public Totals month(String month){validateMonth(month);return totals(month);}
    public List<String> months(){return jdbc.queryForList("SELECT DISTINCT payroll_month FROM payroll_month WHERE delete_status=0 ORDER BY payroll_month DESC",String.class);}
    public boolean isPaymentProof(Long cashFlowId){return cashFlowId!=null && jdbc.queryForObject("SELECT COUNT(*) FROM payroll_payment WHERE delete_status=0 AND cash_flow_id=?",Long.class,cashFlowId)>0;}
    public Set<Long> proofIds(){return new HashSet<>(jdbc.queryForList("SELECT cash_flow_id FROM payroll_payment WHERE delete_status=0 AND cash_flow_id IS NOT NULL",Long.class));}
    public void assertCashFlowMutable(Long id){
        if(id==null)return;
        jdbc.queryForList("SELECT id FROM cash_flow WHERE id=? AND delete_status=0 FOR UPDATE",id);
        if(!jdbc.queryForList("SELECT id FROM payroll_payment WHERE cash_flow_id=? AND delete_status=0 FOR UPDATE",id).isEmpty())throw new IllegalArgumentException("该流水已作为工资付款凭证，请在薪资模块核对");
    }
    public Map<Long,BigDecimal> paidByUser(String month){
        validateMonth(month);Map<Long,BigDecimal> result=new LinkedHashMap<>();
        jdbc.query("SELECT p.payer_user_id,SUM(p.amount) AS amount FROM payroll_payment p JOIN payroll_month m ON m.id=p.month_id WHERE p.delete_status=0 AND m.delete_status=0 AND m.status='CONFIRMED' AND m.payroll_month=? GROUP BY p.payer_user_id",rs->{result.put(rs.getLong("payer_user_id"),decimal(rs.getBigDecimal("amount")));},month);return result;
    }
    /** Caller owns transaction; locks are identical to lifecycle month locks. */
    public long lockAndRequirePaid(String month){
        validateMonth(month);if(month.compareTo(FIRST_MONTH)<0)return 0L;
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT id,status,revision,total_amount FROM payroll_month WHERE delete_status=0 AND payroll_month=? ORDER BY id FOR UPDATE",month);
        if(rows.size()!=1||!"CONFIRMED".equals(rows.get(0).get("status")))throw new IllegalArgumentException("本月工资单尚未确认，暂缓分账结算");
        // Locking/current reads: never compute the gate from an earlier RR view.
        BigDecimal cost=decimal(rows.get(0).get("total_amount")),paid=ZERO;
        for(Map<String,Object> p:jdbc.queryForList("SELECT id,amount FROM payroll_payment WHERE month_id=? AND delete_status=0 ORDER BY id FOR UPDATE",rows.get(0).get("id"))) paid=paid.add(decimal(p.get("amount")));
        if(cost.subtract(paid).signum()!=0)throw new IllegalArgumentException("本月工资尚未付清，暂缓分账结算");return ((Number)rows.get(0).get("revision")).longValue();
    }
    public void lockCashFlowMonth(String month){
        validateMonth(month);LocalDate from=LocalDate.parse(month+"-01");
        jdbc.queryForList("SELECT id FROM cash_flow WHERE occur_time>=? AND occur_time<? AND delete_status=0 ORDER BY id FOR UPDATE",from.atStartOfDay(),from.plusMonths(1).atStartOfDay());
    }
    public String blockedReason(String month){
        if(month.compareTo(FIRST_MONTH)<0)return null;Totals t=month(month);if(!t.confirmed)return "本月工资单尚未确认";return t.unpaid.signum()!=0?"本月工资尚未付清":null;
    }
    private List<Map<String,Object>> allocations(){return jdbc.queryForList("SELECT a.* FROM payroll_allocation a JOIN payroll_month m ON m.id=a.month_id WHERE a.delete_status=0 AND m.delete_status=0 AND m.status='CONFIRMED'");}
    public BigDecimal deviceCost(Long equipmentId){BigDecimal sum=ZERO;for(Map<String,Object>a:allocations())if(numberEquals(a.get("equipment_id"),equipmentId))sum=sum.add(decimal(a.get("amount")));return sum.setScale(3);}
    public BigDecimal devicePeriodCost(Long id,LocalDate from,LocalDate to){BigDecimal sum=ZERO;for(Map<String,Object>a:allocations())if(numberEquals(a.get("equipment_id"),id))sum=sum.add(inRange(a,from,to));return sum.setScale(3);}
    public BigDecimal periodCost(LocalDate from,LocalDate to,Long categoryId){BigDecimal sum=ZERO;for(Map<String,Object>a:allocations())if(categoryId==null||numberEquals(a.get("category_id"),categoryId))sum=sum.add(inRange(a,from,to));return sum.setScale(3);}
    private static BigDecimal inRange(Map<String,Object>a,LocalDate from,LocalDate to){
        LocalDate start=LocalDate.parse(String.valueOf(a.get("held_from"))),end=LocalDate.parse(String.valueOf(a.get("held_to")));
        if(to.isBefore(start)||from.isAfter(end)||to.isBefore(from))return ZERO;
        long days=end.toEpochDay()-start.toEpochDay()+1;if(days<=0)throw new IllegalArgumentException("工资分摊快照日期无效");
        long lo=Math.max(0,from.toEpochDay()-start.toEpochDay()),hi=Math.min(days,to.toEpochDay()-start.toEpochDay()+1);
        BigInteger[] split=decimal(a.get("amount")).movePointRight(3).toBigIntegerExact().divideAndRemainder(BigInteger.valueOf(days));
        BigInteger first=split[0].multiply(BigInteger.valueOf(lo)).add(BigInteger.valueOf(Math.min(lo,split[1].longValue())));
        BigInteger last=split[0].multiply(BigInteger.valueOf(hi)).add(BigInteger.valueOf(Math.min(hi,split[1].longValue())));
        return new BigDecimal(last.subtract(first),3);
    }
    private static boolean numberEquals(Object value,Long id){return id!=null&&value instanceof Number&&((Number)value).longValue()==id.longValue();}
    private static BigDecimal decimal(Object n){return n==null?ZERO:new BigDecimal(n.toString()).setScale(3);}
    private static void validateMonth(String month){if(month==null||!month.matches("\\d{4}-(0[1-9]|1[0-2])"))throw new IllegalArgumentException("工资月份格式无效");}
}
