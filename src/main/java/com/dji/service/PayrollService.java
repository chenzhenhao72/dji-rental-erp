package com.dji.service;
import com.dji.entity.*;
import com.dji.repository.*;
import com.dji.common.dto.PayrollDTO;
import com.dji.security.SecurityUtils;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import java.math.*;
import java.time.*;
import java.util.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
@Service public class PayrollService    {
    @org.springframework.beans.factory.annotation.Value("${cross-site-sync.target.enabled:false}") private boolean targetEnabled;
    private final PayrollMonthRepository months;
    private final PayrollEmployeeRepository employees;
    private final PayrollAllocationRepository allocations;
    private final PayrollPaymentRepository payments;
    private final PayrollAuditRepository audits;
    private final PayrollLockRepository locks;
    private final UserRepository users;
    private final ObjectMapper json;
    private final Clock clock;
    @Autowired private PayrollCommissionService commission;
    @Autowired public PayrollService(PayrollMonthRepository m,PayrollEmployeeRepository e,PayrollAllocationRepository a,PayrollPaymentRepository p,PayrollAuditRepository au,PayrollLockRepository l,UserRepository u,ObjectMapper j)   {
        this(m,e,a,p,au,l,u,j,Clock.system(ZoneId.of("Asia/Shanghai")));
    }
    public PayrollService(PayrollMonthRepository m,PayrollEmployeeRepository e,PayrollAllocationRepository a,PayrollPaymentRepository p,PayrollAuditRepository au,PayrollLockRepository l,UserRepository u,ObjectMapper j,Clock c)   {
        months=m;
        employees=e;
        allocations=a;
        payments=p;
        audits=au;
        locks=l;
        users=u;
        json=j;
        clock=c;
    }
    public List<Map<String,Object>> userSelector() { return users.payrollSelector(); }
    public Page<PayrollMonth> page(int current,int size,String month)   {
        QueryWrapper<PayrollMonth> q=new QueryWrapper<>();
        if(month!=null)   {
            parse(month);
            q.eq("payroll_month",month);
        }
        q.orderByDesc("payroll_month");
        return months.selectPage(new Page<>(Math.max(1,current),Math.min(100,Math.max(1,size))),q);
    }
    public Map<String,Object> month(String month)   {
        parse(month);
        List<PayrollMonth> found=months.selectList(new QueryWrapper<PayrollMonth>().eq("payroll_month",month).orderByAsc("source_site"));
        PayrollMonth m=found.isEmpty()?null:found.get(0);
        if(m==null)   {
            Map<String,Object> n=new LinkedHashMap<>();
            n.put("month",month);
            n.put("status","NONE");
            n.put("revision",0);
            n.put("employees",Collections.emptyList());
            n.put("allocations",Collections.emptyList());
            n.put("payments",Collections.emptyList());
            n.put("audits",Collections.emptyList());
            n.put("readonly",targetEnabled);
            n.put("totalAmount",BigDecimal.ZERO.setScale(3));
            n.put("paidAmount",BigDecimal.ZERO.setScale(3));
            n.put("unpaidAmount",BigDecimal.ZERO.setScale(3));
            return n;
        }
        return detail(m.getId());
    }
    public Map<String,Object> detail(Long id)   {
        PayrollMonth m=required(id,false);
        Map<String,Object> d=json.convertValue(m,Map.class);
        List<PayrollPayment> pp=payList(id);
        BigDecimal paid=sum(pp);
        d.put("paidAmount",paid);
        d.put("unpaidAmount",m.getTotalAmount().subtract(paid));
        d.put("readonly",targetEnabled||!"LOCAL".equals(m.getSourceSite()));
        List<Map<String,Object>> ee=new ArrayList<>();
        BigDecimal displayedTotal=BigDecimal.ZERO.setScale(3);
        for(PayrollEmployee e:empList(id))   {
            Map<String,Object> x=json.convertValue(e,Map.class);
            BigDecimal ep=pp.stream().filter(p->e.getId().equals(p.getEmployeeId())).map(PayrollPayment::getAmount).reduce(BigDecimal.ZERO,BigDecimal::add);
            if(commission!=null) {
                Map<String,Object> comp=commission.compensation(e.getId());
                x.put("baseAmount",comp.getOrDefault("baseAmount",e.getAmount()));
                x.put("perOrderAmount",comp.getOrDefault("perOrderAmount",BigDecimal.ZERO.setScale(3)));
                x.put("orderCount",comp.getOrDefault("orderCount",0));x.put("commissionAmount",comp.getOrDefault("commissionAmount",BigDecimal.ZERO.setScale(3)));
                if("DRAFT".equals(m.getStatus())&&!Boolean.TRUE.equals(d.get("readonly"))) {
                    Map<String,Object> live=commission.calculate(m.getMonth(),e.getUserId(),(BigDecimal)x.get("baseAmount"),(BigDecimal)x.get("perOrderAmount"),false);
                    for(String key:Arrays.asList("orderCount","commissionAmount","amount","calculationToken")) x.put(key,live.get(key));
                    x.put("unresolvedCount",((List<?>)live.get("unresolved")).size());
                    x.put("requiresSave",comp.isEmpty()||!Objects.equals(comp.get("calculationToken"),live.get("calculationToken")));
                }
            }
            displayedTotal=displayedTotal.add((BigDecimal)x.get("amount"));
            x.put("paidAmount",ep);
            x.put("unpaidAmount",((BigDecimal)x.get("amount")).subtract(ep));
            ee.add(x);
        }
        d.put("employees",ee);
        if("DRAFT".equals(m.getStatus())) {d.put("totalAmount",displayedTotal);d.put("unpaidAmount",displayedTotal.subtract(paid));}
        d.put("payments",pp);
        d.put("allocations",("CONFIRMED".equals(m.getStatus())?allocations.latest(id):Collections.emptyList()));
        d.put("audits",audits.selectList(new QueryWrapper<PayrollAudit>().eq("month_id",id).orderByAsc("occurred_at","id")));
        return d;
    }
    @Transactional public Map<String,Object> save(PayrollDTO dto)   {
        if(targetEnabled)fail("同步站工资只读");
        YearMonth ym=parse(dto.getMonth());
        PayrollMonth m=months.lockMonth(dto.getMonth());
        if(m==null)   {
            if(dto.getRevision()==null||dto.getRevision()!=0)fail("版本冲突");
            m=new PayrollMonth();
            m.setMonth(ym.toString());
            m.setStatus("DRAFT");
            m.setRevision(0L);
            m.setSourceSite("LOCAL");
            m.setTotalAmount(BigDecimal.ZERO.setScale(3));
            try   {
                months.insert(m);
            }
            catch(org.springframework.dao.DuplicateKeyException concurrent)   {
                m=months.lockMonth(dto.getMonth());
                if(m==null)throw concurrent;
            }
        }
        check(m,dto.getRevision());
        if(!"DRAFT".equals(m.getStatus()))fail("仅草稿可编辑");
        String before=snapshot(m.getId());
        if(dto.getEmployees()==null)fail("缺少员工明细");
        Map<Long,PayrollEmployee> previous=new HashMap<>(); for(PayrollEmployee old:empList(m.getId()))previous.put(old.getUserId(),old);
        Map<Long,Map<String,Object>> calculations=new HashMap<>();
        Set<Long> seen=new HashSet<>();
        List<PayrollEmployee> rows=new ArrayList<>();
        BigDecimal total=BigDecimal.ZERO.setScale(3);
        for(PayrollDTO.Employee input:dto.getEmployees())   {
            if(input.getUserId()==null||!seen.add(input.getUserId()))fail("员工重复或缺失");
            User u=users.selectById(input.getUserId());
            if(u==null)fail("员工不存在");
            PayrollEmployee e=new PayrollEmployee();
            e.setMonthId(m.getId());
            e.setEmployeeKey("LOCAL:"+u.getId());
            e.setUserId(u.getId());
            e.setUsername(u.getUsername());
            e.setUserName(u.getName());
            if(input.getBaseAmount()!=null||input.getPerOrderAmount()!=null) {
                if(commission==null||input.getBaseAmount()==null||input.getPerOrderAmount()==null)fail("固定工资与每单提成均需填写");
                Map<String,Object> c=commission.calculate(dto.getMonth(),u.getId(),input.getBaseAmount(),input.getPerOrderAmount(),true);
                e.setAmount((BigDecimal)c.get("amount"));calculations.put(u.getId(),c);
            } else {
                PayrollEmployee old=previous.get(u.getId());
                if(commission!=null&&old!=null&&!commission.compensation(old.getId()).isEmpty())fail("工资已拆分，请刷新页面后保存");
                e.setAmount(PayrollAllocationEngine.money(input.getAmount()));
            }
            e.setRemark(input.getRemark());
            total=total.add(e.getAmount());
            rows.add(e);
        }
        if(commission!=null)commission.clearDraft(m.getId());
        employees.removeDraft(m.getId());
        for(PayrollEmployee e:rows) {employees.insert(e);if(calculations.containsKey(e.getUserId()))commission.saveCompensation(e.getId(),calculations.get(e.getUserId()));}
        m.setTotalAmount(PayrollAllocationEngine.money(total));
        advance(m);
        audit(m,"SAVE",before);
        return detail(m.getId());
    }
    public Map<String,Object> preview(Long id)   {
        PayrollMonth m=required(id,false);
        List<String> reasons=new ArrayList<>();
        List<PayrollAllocation> aa=Collections.emptyList();
        try   {
            confirmable(m);
            aa=basis(m,false);
            commissionChecks(m,false);
        }
        catch(IllegalArgumentException ex)   {
            reasons.add(ex.getMessage());
        }
        Map<String,Object> out=new LinkedHashMap<>();
        out.put("allocations",aa);
        out.put("blockingReasons",reasons);
        out.put("canConfirm",reasons.isEmpty());
        out.put("calculationToken",commissionToken(m,false));
        return out;
    }
    @Transactional public Map<String,Object> confirm(Long id,Long revision) { return confirm(id,revision,null); }
    @Transactional public Map<String,Object> confirm(Long id,Long revision,String calculationToken)   {
        PayrollMonth m=required(id,true);
        check(m,revision);
        confirmable(m);
        String before=snapshot(id);
        List<PayrollAllocation> aa=basis(m,true);
        Map<Long,Map<String,Object>> commissionValues=commissionChecks(m,true);
        if(!commissionValues.isEmpty()&&!Objects.equals(calculationToken,token(commissionValues)))fail("计提依据已变化或缺少预览版本，请保存并重新预览");
        m.setStatus("CONFIRMED");
        m.setConfirmedAt(LocalDateTime.now(clock));
        m.setConfirmedBy(SecurityUtils.getCurrentUserId());
        advance(m);
        for(PayrollAllocation a:aa)   {
            a.setMonthId(id);
            a.setRevision(m.getRevision());
            allocations.insert(a);
        }
        for(Map.Entry<Long,Map<String,Object>> c:commissionValues.entrySet())commission.snapshot(id,m.getRevision(),c.getKey(),c.getValue());
        audit(m,"CONFIRM",before,confirmationSnapshot(m,commissionValues));
        return detail(id);
    }
    @Transactional public Map<String,Object> withdraw(Long id,Long revision,String reason)   {
        PayrollMonth m=required(id,true);
        check(m,revision);
        if(!"CONFIRMED".equals(m.getStatus())||!payList(id).isEmpty()||locks.settled(m.getMonth())>0)fail("已支付或结算的工资不可撤回");
        if(blank(reason)||reason.length()>200)fail("撤回理由必填且最多200字符");
        String before=snapshot(id);
        allocations.delete(new QueryWrapper<PayrollAllocation>().eq("month_id",id));
        m.setStatus("DRAFT");
        m.setConfirmedAt(null);
        m.setConfirmedBy(null);
        advance(m);
        audit(m,"WITHDRAW: "+reason,before);
        return detail(id);
    }
    @Transactional public Map<String,Object> pay(Long id,PayrollDTO dto)   {
        PayrollMonth m=required(id,true);
        if(targetEnabled||!"LOCAL".equals(m.getSourceSite()))fail("同步工资只读");
        if(blank(dto.getRequestId())||dto.getRequestId().length()>128)fail("支付请求标识必填且最多128字符");
        BigDecimal amount=PayrollAllocationEngine.money(dto.getAmount());
        String hash=hash(encode(Arrays.asList(id,dto.getEmployeeId(),dto.getPayerUserId(),amount,dto.getPaymentDate(),dto.getProofNote(),dto.getCashFlowId())));
        PayrollPayment old=payments.byRequest(dto.getRequestId());
        if(old!=null)   {
            if(!hash.equals(old.getPayloadHash()))fail("请求标识已用于不同支付");
            return detail(id);
        }
        check(m,dto.getRevision());
        if(!"CONFIRMED".equals(m.getStatus())||locks.settled(m.getMonth())>0)fail("工资未确认或已结算");
        if(amount.signum()<=0||dto.getPaymentDate()==null||dto.getPaymentDate().isAfter(LocalDate.now(clock))||blank(dto.getProofNote()))fail("支付金额/日期/凭证无效");
        PayrollEmployee e=employees.lockId(dto.getEmployeeId());
        if(e==null||!id.equals(e.getMonthId()))fail("工资员工不匹配");
        User payer=users.selectById(dto.getPayerUserId());
        if(payer==null)fail("付款人不存在");
        List<PayrollPayment> pp=payList(id);
        BigDecimal empPaid=pp.stream().filter(p->e.getId().equals(p.getEmployeeId())).map(PayrollPayment::getAmount).reduce(BigDecimal.ZERO,BigDecimal::add);
        if(empPaid.add(amount).compareTo(e.getAmount())>0||sum(pp).add(amount).compareTo(m.getTotalAmount())>0)fail("支付超过剩余工资");
        if(dto.getCashFlowId()!=null)   {
            CashFlow cf=locks.cash(dto.getCashFlowId());
            if(cf==null||!Integer.valueOf(2).equals(cf.getType())||cf.getAmount().compareTo(amount)!=0||!Objects.equals(cf.getCreateUser(),payer.getId())||cf.getOccurTime()==null||!cf.getOccurTime().toLocalDate().equals(dto.getPaymentDate())||locks.settled(YearMonth.from(cf.getOccurTime()).toString())>0||payments.selectCount(new QueryWrapper<PayrollPayment>().eq("cash_flow_id",cf.getId()))>0)fail("资金流水不符合工资凭证条件");
        }
        String before=snapshot(id);
        PayrollPayment p=new PayrollPayment();
        p.setMonthId(id);
        p.setEmployeeId(e.getId());
        p.setPayerUserId(payer.getId());
        p.setPayerName(payer.getName());
        p.setAmount(amount);
        p.setPaymentDate(dto.getPaymentDate());
        p.setProofNote(dto.getProofNote());
        p.setCashFlowId(dto.getCashFlowId());
        p.setRequestId(dto.getRequestId());
        p.setPayloadHash(hash);
        payments.insert(p);
        advance(m);
        // Snapshots retain their confirmation revision: expose latest immutable basis independently of payment version.
        audit(m,"PAY",before);
        return detail(id);
    }
    private List<PayrollAllocation> basis(PayrollMonth m,boolean lock)   {
        List<Equipment> eq=lock?locks.equipment():equipmentRead();
        List<EquipmentSale> ss=lock?locks.sales():saleRead();
        Map<Long,EquipmentSale> map=new HashMap<>();
        for(EquipmentSale s:ss)map.put(s.getEquipmentId(),s);
        return PayrollAllocationEngine.allocate(m.getMonth(),m.getTotalAmount(),eq,map);
    }
    private List<Equipment> equipmentRead()   {
        return locks.readEquipment();
    }
    private List<EquipmentSale> saleRead()   {
        return locks.readSales();
    }
    private Map<Long,Map<String,Object>> commissionChecks(PayrollMonth m,boolean lock) {
        Map<Long,Map<String,Object>> result=new TreeMap<>();if(commission==null)return result;
        for(PayrollEmployee e:empList(m.getId())) {
            Map<String,Object> saved=commission.compensation(e.getId());if(saved.isEmpty())continue;
            Map<String,Object> live=commission.calculate(m.getMonth(),e.getUserId(),(BigDecimal)saved.get("baseAmount"),(BigDecimal)saved.get("perOrderAmount"),lock);
            if(!((List<?>)live.get("unresolved")).isEmpty())fail("存在历史订单待核对，请处理后再确认工资");
            if(!Objects.equals(saved.get("calculationToken"),live.get("calculationToken"))||e.getAmount().compareTo((BigDecimal)live.get("amount"))!=0)fail("订单计提依据已变化，请保存草稿并重新预览");
            result.put(e.getUserId(),live);
        }return result;
    }
    private String token(Map<Long,Map<String,Object>> values) {StringBuilder b=new StringBuilder();for(Map.Entry<Long,Map<String,Object>> e:values.entrySet())b.append(e.getKey()).append(":").append(e.getValue().get("calculationToken")).append(";");return PayrollCommissionService.hash(b.toString());}
    private String commissionToken(PayrollMonth m,boolean lock) {
        try{return token(commissionChecks(m,lock));}catch(IllegalArgumentException e){return null;}
    }
    public Map<String,Object> commissionDetail(String month,Long userId,BigDecimal baseAmount,BigDecimal perOrderAmount) {
        Map<String,Object> d=month(month);
        if("CONFIRMED".equals(d.get("status"))) {
            Map<String,Object> out=new LinkedHashMap<>();out.put("items",frozenCommissionItems(Long.valueOf(d.get("id").toString()),userId));out.put("unresolved",Collections.emptyList());out.put("frozen",true);return out;
        }
        if(Boolean.TRUE.equals(d.get("readonly")))fail("同步工资明细保持来源快照，不在本地重算");
        return commission.calculate(month,userId,baseAmount,perOrderAmount,false);
    }
    /** Enrich only from the active confirmation audit, never from current rental orders. */
    private List<Map<String,Object>> frozenCommissionItems(Long monthId,Long userId) {
        List<Map<String,Object>> items=new ArrayList<>();
        for(Map<String,Object> row:commission.snapshots(monthId,userId))items.add(new LinkedHashMap<>(row));
        if(items.isEmpty())return items;
        for(Map<String,Object> version:settlementSnapshots(monthId)) {
            if(!Boolean.TRUE.equals(version.get("active"))||!Boolean.TRUE.equals(version.get("available")))continue;
            Map<String,Object> snapshot=settlementSnapshot(monthId,Long.valueOf(version.get("snapshotId").toString()));
            Object basis=snapshot.get("commissionBasis");if(!(basis instanceof Map))break;
            Object employee=((Map<?,?>)basis).get(userId.toString());if(!(employee instanceof Map))break;
            Object frozen=((Map<?,?>)employee).get("items");if(!(frozen instanceof List))break;
            Map<String,Map<?,?>> byOrder=new HashMap<>();
            for(Object entry:(List<?>)frozen)if(entry instanceof Map){Map<?,?> row=(Map<?,?>)entry;if(row.get("orderId")!=null)byOrder.put(row.get("orderId").toString(),row);}
            for(Map<String,Object> row:items){Map<?,?> original=byOrder.get(String.valueOf(row.get("orderId")));if(original!=null)for(String key:Arrays.asList("sourceShopName","platformName"))if(original.get(key) instanceof String)row.put(key,original.get(key));}
            break;
        }
        return items;
    }
    private void confirmable(PayrollMonth m)   {
        if(targetEnabled||!"LOCAL".equals(m.getSourceSite())||!"DRAFT".equals(m.getStatus()))fail("仅本地草稿可确认");
        if(!parse(m.getMonth()).isBefore(YearMonth.now(clock)))fail("只能确认已结束月份");
        if(locks.settled(m.getMonth())>0)fail("月份已结算");
        Set<Long> ids=new HashSet<>();
        BigDecimal total=BigDecimal.ZERO.setScale(3);
        for(PayrollEmployee e:empList(m.getId()))   {
            if(e.getUserId()==null||!ids.add(e.getUserId())||users.selectById(e.getUserId())==null)fail("员工档案不存在或重复");
            total=total.add(PayrollAllocationEngine.money(e.getAmount()));
        }
        if(total.compareTo(m.getTotalAmount())!=0)fail("工资汇总与明细不一致");
    }
    private PayrollMonth required(Long id,boolean lock)   {
        PayrollMonth m=lock?months.lockId(id):months.selectById(id);
        if(m==null)fail("工资月份不存在");
        return m;
    }
    private void check(PayrollMonth m,Long revision)   {
        if(targetEnabled||!"LOCAL".equals(m.getSourceSite()))fail("同步工资只读");
        if(!Objects.equals(m.getRevision(),revision))fail("版本冲突，请刷新");
    }
    private YearMonth parse(String s)   {
        try   {
            YearMonth ym=YearMonth.parse(s);
            if(!ym.toString().equals(s)||ym.isBefore(YearMonth.of(2026,10)))fail("工资生效月份为2026-10");
            return ym;
        }
        catch(Exception e)   {
            throw new IllegalArgumentException("月份格式必须YYYY-MM且不早于2026-10");
        }
    }
    private List<PayrollEmployee> empList(Long id)   {
        return employees.selectList(new QueryWrapper<PayrollEmployee>().eq("month_id",id).orderByAsc("id"));
    }
    private List<PayrollPayment> payList(Long id)   {
        return payments.selectList(new QueryWrapper<PayrollPayment>().eq("month_id",id).orderByAsc("id"));
    }
    private BigDecimal sum(List<PayrollPayment> pp)   {
        return pp.stream().map(PayrollPayment::getAmount).reduce(BigDecimal.ZERO.setScale(3),BigDecimal::add);
    }
    private void advance(PayrollMonth m)   {
        m.setRevision(m.getRevision()+1);
        if(months.updateById(m)!=1)fail("工资月份写入失败");
    }
    private void audit(PayrollMonth m,String action,String before) { audit(m,action,before,snapshot(m.getId())); }
    private void audit(PayrollMonth m,String action,String before,String after)   {
        PayrollAudit a=new PayrollAudit();
        a.setMonthId(m.getId());
        a.setAction(action);
        a.setBeforeJson(before);
        a.setAfterJson(after);
        a.setActorId(SecurityUtils.getCurrentUserId());
        a.setOccurredAt(LocalDateTime.now(clock));
        if(audits.insert(a)!=1)fail("工资审计写入失败");
    }
    /** Confirmation revision, not payment revision. No live reconstruction in this read path. */
    public List<Map<String,Object>> settlementSnapshots(Long monthId) {
        PayrollMonth month=required(monthId,false);
        List<PayrollAudit> history=audits.selectList(new QueryWrapper<PayrollAudit>().eq("month_id",monthId).orderByAsc("occurred_at","id"));
        List<Map<String,Object>> out=new ArrayList<>();
        for(int i=0;i<history.size();i++) {
            PayrollAudit record=history.get(i);if(!"CONFIRM".equals(record.getAction())||!Objects.equals(monthId,record.getMonthId()))continue;
            boolean revoked=false,hasLaterConfirmation=false;
            for(int j=i+1;j<history.size();j++){String action=history.get(j).getAction();if(action!=null&&action.startsWith("WITHDRAW"))revoked=true;if("CONFIRM".equals(action))hasLaterConfirmation=true;}
            Map<String,Object> item=new LinkedHashMap<>();item.put("snapshotId",record.getId().toString());item.put("recordedAt",record.getOccurredAt());item.put("revoked",revoked);item.put("active",!revoked&&!hasLaterConfirmation&&"CONFIRMED".equals(month.getStatus()));
            try {Map<String,Object> frozen=parseFrozen(record,month);for(String key:Arrays.asList("month","revision","totalAmount","confirmedAt","confirmedBy","confirmedByName"))item.put(key,frozen.get(key));item.put("available",true);}
            catch(IllegalArgumentException invalid){item.put("available",false);item.put("error",invalid.getMessage());}
            out.add(item);
        }
        Collections.reverse(out);return out;
    }
    public Map<String,Object> settlementSnapshot(Long monthId,Long snapshotId) {
        PayrollMonth month=required(monthId,false);
        List<PayrollAudit> history=audits.selectList(new QueryWrapper<PayrollAudit>().eq("month_id",monthId).orderByAsc("occurred_at","id"));
        PayrollAudit selected=null;for(PayrollAudit record:history)if(Objects.equals(record.getId(),snapshotId)&&Objects.equals(record.getMonthId(),monthId)&&"CONFIRM".equals(record.getAction()))selected=record;
        if(selected==null)fail("结算快照不存在或不属于该工资月份");
        Map<String,Object> out=parseFrozen(selected,month);out.remove("payments");out.remove("paidAmount");out.remove("unpaidAmount");out.remove("audits");
        for(Object e:(List<?>)out.getOrDefault("employees",Collections.emptyList()))if(e instanceof Map){((Map<?,?>)e).remove("paidAmount");((Map<?,?>)e).remove("unpaidAmount");}
        for(Map<String,Object> version:settlementSnapshots(monthId))if(snapshotId.toString().equals(version.get("snapshotId"))){out.put("revoked",version.get("revoked"));out.put("active",version.get("active"));}
        out.put("snapshotId",snapshotId.toString());out.put("frozen",true);return out;
    }
    private Map<String,Object> parseFrozen(PayrollAudit record,PayrollMonth month) {
        Map<String,Object> data;
        try {data=json.readerFor(Map.class).with(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readValue(record.getAfterJson());}
        catch(Exception invalid){throw new IllegalArgumentException("历史结算快照损坏，请核对原始工资审计，未重新计算");}
        if(data==null||!Objects.equals(month.getMonth(),data.get("month")))throw new IllegalArgumentException("结算快照月份不匹配");
        List<String> missing=new ArrayList<>();
        for(String key:Arrays.asList("confirmedAt","confirmedBy","confirmedByName","employees","commissionBasis","allocations"))if(data.get(key)==null)missing.add(key);
        if(data.get("employees")==null)data.put("employees",Collections.emptyList());
        if(!(data.get("employees") instanceof List))throw new IllegalArgumentException("历史结算快照员工信息损坏，未重新计算");
        for(Object entry:(List<?>)data.get("employees"))if(entry instanceof Map){Map<?,?> row=(Map<?,?>)entry;for(String key:Arrays.asList("userName","baseAmount","perOrderAmount","orderCount","commissionAmount"))if(row.get(key)==null)missing.add("员工"+row.get("userId")+"."+key);}
        if(data.get("confirmedByName")==null)data.put("confirmedByName","未记录");data.put("missingFields",missing);stringifySnapshotIds(data);return data;
    }
    private void stringifySnapshotIds(Object value) {
        if(value instanceof Map){Map<String,Object> map=(Map<String,Object>)value;for(String key:new ArrayList<>(map.keySet())){Object item=map.get(key);if(item!=null&&(key.equals("id")||key.endsWith("Id")||key.equals("confirmedBy")||key.equals("revision")))map.put(key,item.toString());else stringifySnapshotIds(item);}}
        else if(value instanceof List)for(Object item:(List<?>)value)stringifySnapshotIds(item);
    }
    private String confirmationSnapshot(PayrollMonth month,Map<Long,Map<String,Object>> commissionValues) {
        Map<String,Object> data=detail(month.getId());data.remove("audits");data.remove("payments");data.remove("paidAmount");data.remove("unpaidAmount");
        Map<String,Object> basis=new LinkedHashMap<>();for(Map.Entry<Long,Map<String,Object>> item:commissionValues.entrySet())basis.put(item.getKey().toString(),item.getValue());data.put("commissionBasis",basis);
        User actor=month.getConfirmedBy()==null?null:users.selectById(month.getConfirmedBy());data.put("confirmedByName",actor==null||actor.getName()==null?"未记录":actor.getName());
        return encode(data);
    }
    private String snapshot(Long id)   {
        Map<String,Object> d=detail(id);
        d.remove("audits");
        return encode(d);
    }
    private String encode(Object v)   {
        try   {
            return json.writeValueAsString(v);
        }
        catch(Exception e)   {
            throw new IllegalArgumentException("工资序列化失败",e);
        }
    }
    private String hash(String s)   {
        try   {
            byte[] b=MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder out=new StringBuilder();
            for(byte x:b)out.append(String.format("%02x",x&255));
            return out.toString();
        }
        catch(Exception e)   {
            throw new IllegalStateException(e);
        }
    }
    private boolean blank(String s)   {
        return s==null||s.trim().isEmpty();
    }
    private void fail(String s)   {
        throw new IllegalArgumentException(s);
    }
}
