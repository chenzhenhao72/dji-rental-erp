package com.dji.service;

import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.dao.DuplicateKeyException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.time.*;
import java.util.*;

/** Immutable first-confirmation evidence and server-owned payroll calculation. */
@Service
public class PayrollCommissionService {
 private static final BigDecimal ZERO = new BigDecimal("0.000");
 private static final Set<String> ELIGIBLE = new HashSet<>(Arrays.asList("CONFIRMED","SHIPPED","DELIVERED","RETURNING","COMPLETED"));
 private final JdbcTemplate jdbc;
 private final Clock clock;
 @Value("${cross-site-sync.target.enabled:false}") private boolean targetEnabled;
 @Autowired public PayrollCommissionService(JdbcTemplate jdbc) {this(jdbc,Clock.system(ZoneId.of("Asia/Shanghai")));}
 public PayrollCommissionService(JdbcTemplate jdbc,Clock clock) {this.jdbc=jdbc;this.clock=clock;}
 private static final RowMapper<Map<String,Object>> ROW = (rs,n)->{
  Map<String,Object> row=new LinkedHashMap<>(); ResultSetMetaData meta=rs.getMetaData();
  for(int i=1;i<=meta.getColumnCount();i++){
   String name=meta.getColumnLabel(i).toLowerCase(Locale.ROOT);StringBuilder key=new StringBuilder();boolean upper=false;
   for(char c:name.toCharArray()){if(c=='_'){upper=true;continue;}key.append(upper?Character.toUpperCase(c):c);upper=false;}
   Object value=rs.getObject(i); if(value instanceof Timestamp)value=((Timestamp)value).toLocalDateTime().toString();
   if(value instanceof Clob)value=rs.getString(i);
   row.put(key.toString(),value);
  }return row;
 };
 private List<Map<String,Object>> rows(String sql,Object...args){return jdbc.query(sql,ROW,args);}
 private Long id(Object value){return value==null?null:Long.valueOf(value.toString());}
 private boolean yes(Object value){return Boolean.TRUE.equals(value)||"1".equals(String.valueOf(value));}
 private String text(Object value){return value==null?"":value.toString();}
 private YearMonth month(String value){try{if(!value.matches("\\d{4}-(0[1-9]|1[0-2])"))throw new IllegalArgumentException();return YearMonth.parse(value);}catch(Exception e){throw new IllegalArgumentException("工资月份格式无效");}}
 private void writable(){if(targetEnabled)throw new IllegalArgumentException("同步工资只读");}
 private void lockOpenMonths(Collection<String> months){
  for(String value:new TreeSet<>(months)) for(Map<String,Object> m:rows("SELECT id,status,source_site FROM payroll_month WHERE payroll_month=? AND delete_status=FALSE ORDER BY id FOR UPDATE",value))
   if(!"DRAFT".equals(m.get("status"))||!"LOCAL".equals(m.get("sourceSite")))throw new IllegalArgumentException("相关工资月份已锁定，历史计提依据保持不变");
 }
 @Transactional public void recordConfirmation(Long orderId,Long userId){
  if(targetEnabled)return; // Read-only replica never originates commission facts.
  if(orderId==null||userId==null)throw new IllegalArgumentException("确认订单需要有效的计提归属");
  LocalDateTime now=LocalDateTime.now(clock);
  try{jdbc.update("INSERT INTO payroll_order_confirmation(order_id,user_id,confirmed_at,evidence_kind,excluded,recorded_at) VALUES(?,?,?,'LIVE',FALSE,?)",orderId,userId,now,now);}
  catch(DuplicateKeyException duplicate){/* First successful confirmation is immutable. */}
 }
 /** An explicit historical adjudication, never a change to rental_order ownership or dates. */
 @Transactional public void review(String reviewMonth,Long orderId,Long employeeId,LocalDateTime confirmedAt,boolean excluded,String reason,Long actorId){
  writable();month(reviewMonth);
  if(actorId==null||reason==null||reason.trim().isEmpty()||reason.length()>500)throw new IllegalArgumentException("历史核对需操作人及不超过500字的依据说明");
  if(!excluded&&(employeeId==null||confirmedAt==null))throw new IllegalArgumentException("请核对员工及首次确认时间");
  if(confirmedAt!=null&&confirmedAt.isAfter(LocalDateTime.now(clock)))throw new IllegalArgumentException("确认时间不得晚于现在");
  Set<String> lockMonths=new TreeSet<>();lockMonths.add(reviewMonth);if(confirmedAt!=null)lockMonths.add(YearMonth.from(confirmedAt).toString());lockOpenMonths(lockMonths);
  List<Map<String,Object>> order=rows("SELECT id,create_user,status,delete_status,history_source_site FROM rental_order WHERE id=? FOR UPDATE",orderId);
  if(order.isEmpty())throw new IllegalArgumentException("订单不存在");
  Map<String,Object> original=order.get(0);
  if("PENDING".equals(original.get("status"))||yes(original.get("deleteStatus"))||LegacyHistoryMutationGuard.isImported(text(original.get("historySourceSite"))))throw new IllegalArgumentException("仅核对已确认的有效历史订单，待确认订单应走正常确认流程");
  Long creator=id(original.get("createUser"));
  if(creator!=null&&employeeId!=null&&!creator.equals(employeeId))throw new IllegalArgumentException("提成归属需与订单现有创建人一致");
  if(creator!=null)employeeId=creator;
  if(!excluded&&rows("SELECT id FROM sys_user WHERE id=? AND delete_status=FALSE",employeeId).isEmpty())throw new IllegalArgumentException("员工不存在");
  if(!rows("SELECT order_id FROM payroll_order_confirmation WHERE order_id=?",orderId).isEmpty())throw new IllegalArgumentException("已有首次确认依据，请刷新核对");
  jdbc.update("INSERT INTO payroll_order_confirmation(order_id,user_id,confirmed_at,evidence_kind,evidence_ref,excluded,reason,reviewed_by,recorded_at) VALUES(?,?,?,'MANUAL',?,?,?,?,?)",orderId,employeeId,confirmedAt,"review-month:"+reviewMonth,excluded,reason.trim(),actorId,LocalDateTime.now(clock));
 }
 /** All historical rows, classified without mutating the ledger. */
 public List<Map<String,Object>> history(String value,Long employeeId){
  YearMonth ym=month(value);
  String where=employeeId==null?"":" AND (COALESCE(f.user_id,o.create_user)=? OR COALESCE(f.user_id,o.create_user) IS NULL)";
  Object[] args=employeeId==null?new Object[]{ym.plusMonths(1).atDay(1).atStartOfDay()}:new Object[]{ym.plusMonths(1).atDay(1).atStartOfDay(),employeeId};
  List<Map<String,Object>> candidates=rows("SELECT o.id AS order_id,o.order_no,o.equipment_name,o.source_shop_name,o.platform_name,COALESCE(f.user_id,o.create_user) AS user_id,o.status,f.confirmed_at AS fact_confirmed_at,f.evidence_kind,f.evidence_ref,f.reason AS fact_reason,f.recorded_at AS fact_recorded_at,f.reviewed_by AS fact_reviewed_by FROM rental_order o LEFT JOIN payroll_order_confirmation f ON f.order_id=o.id WHERE (f.order_id IS NULL OR f.evidence_kind='PRE_POLICY' OR (f.evidence_kind IN ('AUDIT','MANUAL') AND f.confirmed_at IS NOT NULL)) AND o.delete_status=FALSE AND (o.history_source_site IS NULL OR TRIM(o.history_source_site)='') AND o.status NOT IN ('PENDING','CANCELLED') AND (o.create_time IS NULL OR o.create_time<?)"+where+" ORDER BY o.id",args);
  Map<String,Integer> numbers=auditAliases();
  Set<Long> validOwners=new HashSet<>();for(Map<String,Object> u:rows("SELECT id FROM sys_user WHERE delete_status=FALSE"))validOwners.add(id(u.get("id")));
  PayrollAuditEvidenceResolver.Index evidence=readIndexedEvidence(candidates,numbers);
  for(Map<String,Object> item:candidates){
   boolean recorded=item.get("factConfirmedAt")!=null || "PRE_POLICY".equals(item.get("evidenceKind"));
   Map<String,Object> fact=new LinkedHashMap<>();fact.put("confirmedAt",item.get("factConfirmedAt"));fact.put("evidenceKind",item.get("evidenceKind"));fact.put("evidenceRef",item.get("evidenceRef"));fact.put("reason",item.get("factReason"));fact.put("recordedAt",item.get("factRecordedAt"));fact.put("reviewedBy",item.get("factReviewedBy"));
   item.putAll(evidence.result(item,validOwners.contains(id(item.get("userId")))));
   if(recorded) applyRecordedBasis(item,fact,value);
   else if(Boolean.TRUE.equals(item.get("canReconcile"))&&!value.equals(item.get("confirmedMonth"))&&!"BEFORE_POLICY".equals(item.get("classification"))){item.put("classification","OTHER_MONTH");item.put("reason","明确确认日志属于其他月份，不计入本月");}
   item.put("recorded",recorded);item.put("monthUnknown",!"BEFORE_POLICY".equals(item.get("classification"))&&!item.containsKey("confirmedMonth"));stringifyIds(item);
  }
  return candidates;
 }
 /** A persisted bound is not a first-confirmation timestamp, even when the source log later changes. */
 private void applyRecordedBasis(Map<String,Object> item,Map<String,Object> fact,String requestedMonth){
  String kind=text(fact.get("evidenceKind")),time=text(fact.get("confirmedAt")),storedReason=text(fact.get("reason"));
  // A resolver result describes newly found logs, not necessarily the immutable recorded source.
  for(String key:Arrays.asList("evidenceLabel","evidenceObservedAt","evidenceOperatorName","confirmedMonth"))item.remove(key);
  item.put("evidenceKind",kind);item.put("evidenceSource",kind);item.put("evidenceRef",fact.get("evidenceRef"));
  item.put("recorded",true);item.put("canReconcile",false);item.put("canReview",false);
  item.put("recordedAt",fact.get("recordedAt"));item.put("reviewedBy",fact.get("reviewedBy"));
  item.put("evidenceLabel","AUDIT".equals(kind)?"确认日志":"MANUAL".equals(kind)?"人工核对":"PRE_POLICY".equals(kind)?"起算前状态／履约依据":"LIVE".equals(kind)?"实时确认":"已记录依据");
  if(("AUDIT".equals(kind)||"PRE_POLICY".equals(kind))&&storedReason.contains("操作人："))item.put("evidenceOperatorName",storedReason.substring(storedReason.indexOf("操作人：")+4).split("；",2)[0]);
  if("PRE_POLICY".equals(kind)){
   item.put("classification","BEFORE_POLICY");item.put("reasonCode","PRE_POLICY_PROVEN");item.put("confirmedAt",null);item.put("monthUnknown",false);
   item.put("reason","已按日志归档起算前订单；首次确认时间未记录，不计入、不阻挡本月工资");
   String prefix="依据时间：";int at=storedReason.indexOf(prefix);
   if(at>=0){String observed=storedReason.substring(at+prefix.length()).split("；",2)[0];try{item.put("evidenceObservedAt",LocalDateTime.parse(observed).toString());}catch(Exception ignored){}}
  }else if(time.isEmpty()){
   boolean excluded="MANUAL".equals(kind)&&yes(fact.get("excluded"));
   item.put("confirmedAt",null);item.put("excluded",excluded);item.put("monthUnknown",true);
   item.put("classification",excluded?"EXCLUDED":"RECORDED_UNKNOWN");item.put("reasonCode",excluded?"MANUAL_EXCLUDED":"RECORDED_UNKNOWN");
   item.put("reason",storedReason.isEmpty()?(excluded?"人工核对排除，首次确认时间未记录":"已有依据但未记录首次确认时间，请核查历史记录"):storedReason);
  }else{
   item.put("confirmedAt",time);item.put("confirmedMonth",time.length()>=7?time.substring(0,7):"");item.put("monthUnknown",false);
   String classification=time.compareTo("2026-10-01T00:00")<0?"BEFORE_POLICY":requestedMonth==null||time.startsWith(requestedMonth)?"RECORDED":"OTHER_MONTH";
   item.put("classification",classification);item.put("reasonCode","AUDIT_READY");
   item.put("reason","BEFORE_POLICY".equals(classification)?"确认时间早于起算范围，不阻塞本月工资":"OTHER_MONTH".equals(classification)?"已核定为其他月份，不计入本月":"已按记录的确认依据核定");
  }
 }

 /** Stream the ordered audit rows once; preserve chronology, ambiguous aliases and redaction. */
 private PayrollAuditEvidenceResolver.Index readIndexedEvidence(List<Map<String,Object>> orders, Map<String,Integer> numbers) {
  PayrollAuditEvidenceResolver.Index index=new PayrollAuditEvidenceResolver.Index(orders,numbers,LocalDateTime.now(clock));
  if(!orders.isEmpty())jdbc.query(connection->{
   PreparedStatement ps=connection.prepareStatement("SELECT id,action,target,detail,create_time,operator_name FROM audit_log WHERE module IN ('租赁订单管理','租赁订单') AND delete_status=FALSE ORDER BY create_time,id",ResultSet.TYPE_FORWARD_ONLY,ResultSet.CONCUR_READ_ONLY);
   if(connection.getMetaData().getDatabaseProductName().equalsIgnoreCase("MySQL"))ps.setFetchSize(Integer.MIN_VALUE);
   return ps;
  },(org.springframework.jdbc.core.RowCallbackHandler) rs->index.accept(ROW.mapRow(rs,0)));
  return index;
 }
 private Map<String,Integer> auditAliases(){
  Map<String,Set<String>> matches=new HashMap<>();
  for(Map<String,Object> order:rows("SELECT id AS order_id,order_no FROM rental_order"))for(String key:Arrays.asList(text(order.get("orderId")),"订单 "+order.get("orderId"),text(order.get("orderNo")),"订单 "+order.get("orderNo")))if(!key.isEmpty())matches.computeIfAbsent(key,k->new HashSet<>()).add(text(order.get("orderId")));
  Map<String,Integer> counts=new HashMap<>();for(Map.Entry<String,Set<String>> entry:matches.entrySet())counts.put(entry.getKey(),entry.getValue().size());return counts;
 }
 /** Salary-view scoped, payload-redacted log drawer. */
 public Map<String,Object> evidence(Long orderId) {
  List<Map<String,Object>> orders=rows("SELECT id AS order_id,order_no,equipment_name,create_user AS user_id,status FROM rental_order WHERE id=?",orderId);
  if(orders.isEmpty())throw new IllegalArgumentException("订单不存在");Map<String,Object> order=orders.get(0);Map<String,Integer> numbers=auditAliases();
  Map<String,Object> out=new LinkedHashMap<>(order);out.putAll(readIndexedEvidence(orders,numbers).result(order,order.get("userId")!=null));
  List<Map<String,Object>> facts=rows("SELECT confirmed_at,evidence_kind,evidence_ref,reason,recorded_at,reviewed_by,excluded FROM payroll_order_confirmation WHERE order_id=?",orderId);if(!facts.isEmpty()){out.put("recordedBasis",facts.get(0));applyRecordedBasis(out,facts.get(0),null);}stringifyIds(out);return out;
 }
 /** Explicit POST only. The preview is read-only; apply never overwrites first facts. */
 @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
 public Map<String,Object> reconcile(String value,boolean dryRun,String previewToken,Long actorId){
  writable();YearMonth requested=month(value);if(requested.isBefore(YearMonth.of(2026,10)))throw new IllegalArgumentException("工资及提成从2026年10月开始，9月不补做");
  if(actorId==null)throw new IllegalArgumentException("日志核定需要有效操作人");
  List<Map<String,Object>> candidates=history(value,null);String token=recoveryToken(value,candidates);
  if(!dryRun){
   if(!Objects.equals(token,previewToken))throw new IllegalArgumentException("确认日志或订单已变化，请重新预检");
   Set<String> months=new TreeSet<>();months.add(value);for(Map<String,Object> c:candidates)if(Boolean.TRUE.equals(c.get("canReconcile"))&&!text(c.get("confirmedMonth")).isEmpty())months.add(text(c.get("confirmedMonth")));lockOpenMonths(months);
   for(Map<String,Object> c:candidates)if(Boolean.TRUE.equals(c.get("canReconcile")))rows("SELECT id FROM rental_order WHERE id=? ORDER BY id FOR UPDATE",id(c.get("orderId")));
   candidates=history(value,null);if(!Objects.equals(token,recoveryToken(value,candidates)))throw new IllegalArgumentException("日志核定预检已过期，请重新预检");
  }
  int updated=0,ready=0,manual=0,before=0,other=0,retained=0;
  for(Map<String,Object> c:candidates){
   if("BEFORE_POLICY".equals(c.get("classification")))before++;
   if("OTHER_MONTH".equals(c.get("classification")))other++;
   if(Boolean.TRUE.equals(c.get("recorded"))){retained++;continue;}
   if(Boolean.TRUE.equals(c.get("canReconcile"))){
    ready++;
    if(!dryRun){
     if(!rows("SELECT order_id FROM payroll_order_confirmation WHERE order_id=?",id(c.get("orderId"))).isEmpty()){retained++;continue;}
     boolean prePolicy="PRE_POLICY".equals(c.get("evidenceKind"));
     String reason=prePolicy?"起算前归档；依据时间："+text(c.get("evidenceObservedAt"))+"；操作人："+text(c.get("evidenceOperatorName")):"根据最早有效确认日志核定；操作人："+text(c.get("evidenceOperatorName"));
     jdbc.update("INSERT INTO payroll_order_confirmation(order_id,user_id,confirmed_at,evidence_kind,evidence_ref,excluded,reason,reviewed_by,recorded_at) VALUES(?,?,?,?,?,?,?,?,?)",id(c.get("orderId")),id(c.get("userId")),prePolicy?null:LocalDateTime.parse(text(c.get("confirmedAt"))),prePolicy?"PRE_POLICY":"AUDIT",c.get("evidenceRef"),prePolicy,reason,actorId,LocalDateTime.now(clock));updated++;
    }
   }else manual++;
  }
  Map<String,Object> out=new LinkedHashMap<>();out.put("dryRun",dryRun);out.put("previewToken",token);out.put("items",candidates);out.put("updated",updated);out.put("ready",ready);out.put("manualRequired",manual);out.put("beforePolicy",before);out.put("otherMonth",other);out.put("retained",retained);return out;
 }
 /** Strict outage mode: [from, until) in business time; legacy review keeps its separate behavior. */
 @Transactional(isolation=org.springframework.transaction.annotation.Isolation.SERIALIZABLE)
 public Map<String,Object> reconcileGap(LocalDateTime from, LocalDateTime until, boolean dryRun, String previewToken, Long actorId) {
  writable();
  if (actorId == null || from == null || until == null || !from.isBefore(until)
      || from.isBefore(LocalDate.of(2026,10,1).atStartOfDay()) || until.isAfter(LocalDateTime.now(clock))
      || Duration.between(from,until).compareTo(Duration.ofDays(93)) > 0) {
   throw new IllegalArgumentException("请填写已结束的北京时间补记区间（最多93天）");
  }
  List<Map<String,Object>> ready=new ArrayList<>(), existing=new ArrayList<>(), locked=new ArrayList<>(),
      manual=new ArrayList<>(), added=new ArrayList<>();
  Map<Long,Map<String,Object>> orders=new HashMap<>();
  for(Map<String,Object> o:rows("SELECT o.id,o.create_time,o.history_source_site,f.order_id AS fact_id,f.confirmed_at "
      +"FROM rental_order o LEFT JOIN payroll_order_confirmation f ON f.order_id=o.id "
      +"WHERE o.delete_status=FALSE AND o.status IN ('CONFIRMED','SHIPPED','DELIVERED','RETURNING','COMPLETED') "
      +"AND (o.history_source_site IS NULL OR TRIM(o.history_source_site)='') AND (o.create_time IS NULL OR o.create_time<?)",until)) {
   orders.put(id(o.get("id")),o);
   if(o.get("factId")!=null && (inGap(gapTime(o.get("confirmedAt")),from,until)
       || (o.get("confirmedAt")==null && inGap(gapTime(o.get("createTime")),from,until)))) {
    Map<String,Object> entry=new LinkedHashMap<>();
    entry.put("orderId",text(o.get("id")));
    existing.add(entry);
   }
  }
  existing.sort(Comparator.comparing(x->text(x.get("orderId"))));
  Map<String,Boolean> writableMonths=new HashMap<>();
  for(Map<String,Object> candidate:history(YearMonth.from(until.minusNanos(1)).toString(),null)) {
   Map<String,Object> order=orders.get(id(candidate.get("orderId")));
   if(order==null || order.get("factId")!=null)continue;
   LocalDateTime at=gapTime(candidate.get("confirmedAt"));
   List<?> evidence=(List<?>)candidate.get("evidence");
   if(at!=null && !inGap(at,from,until))continue;
   Map<String,Object> entry=new LinkedHashMap<>();
   for(String key:Arrays.asList("orderId","orderNo","userId","confirmedAt","evidenceRef","reasonCode","status"))entry.put(key,candidate.get(key));
   List<?> confirmations=evidence==null?Collections.emptyList():evidence.stream()
       .filter(e->Boolean.TRUE.equals(((Map<?,?>)e).get("confirmationEvidence")))
       .collect(java.util.stream.Collectors.toList());
   boolean verified = confirmations.size()==1 && Boolean.TRUE.equals(((Map<?,?>)confirmations.get(0)).get("verifiedFirstTransition"));
   if(at==null || !verified || !"AUDIT".equals(candidate.get("evidenceKind"))
      || !Boolean.TRUE.equals(candidate.get("canReconcile"))) {
    if(at!=null || !"BEFORE_POLICY".equals(candidate.get("classification"))) {
     if(at!=null && !verified)entry.put("reasonCode",confirmations.size()>1?"MULTIPLE_CONFIRMATIONS":"MISSING_COMMITTED_TRANSITION");
     manual.add(entry);
    }
    continue;
   }
   entry.put("proofFingerprint",hash(confirmations.get(0).toString()));
   String month=YearMonth.from(at).toString();
   entry.put("month",month);
   if(!writableMonths.computeIfAbsent(month,this::gapMonthOpen)) {
    entry.put("reasonCode","MONTH_LOCKED");
    locked.add(entry);
   } else ready.add(entry);
  }
  String token=hash("gap|"+from+"|"+until+"|"+ready+"|"+existing+"|"+locked+"|"+manual);
  if(!dryRun) {
   if(!Objects.equals(token,previewToken))throw new IllegalArgumentException("依据、订单或工资月份已变化，请重新预览");
   // SERIALIZABLE reads and the order_id primary key prevent concurrent month changes or duplicate facts.
   // An SQL conflict aborts the entire batch; it is never converted to a partially successful response.
   for(Map<String,Object> e:ready) {
    jdbc.update("INSERT INTO payroll_order_confirmation(order_id,user_id,confirmed_at,evidence_kind,evidence_ref,excluded,reason,reviewed_by,recorded_at)"
      +" VALUES(?,?,?,'AUDIT',?,FALSE,?,?,?)",id(e.get("orderId")),id(e.get("userId")),gapTime(e.get("confirmedAt")),
      e.get("evidenceRef"),"中断补记：已核对唯一的首次确认日志",actorId,LocalDateTime.now(clock));
    added.add(e);
   }
  }
  Map<String,Object> result=new LinkedHashMap<>();
  result.put("previewToken",token);
  result.put("ready",ready);result.put("existing",existing);result.put("locked",locked);
  result.put("manualRequired",manual);result.put("added",added);
  return result;
 }
 private boolean gapMonthOpen(String month) {
  for(Map<String,Object> slip:rows("SELECT id,status,source_site FROM payroll_month WHERE payroll_month=? AND delete_status=FALSE",month)) {
   if(!"DRAFT".equals(slip.get("status")) || !"LOCAL".equals(slip.get("sourceSite"))
      || !rows("SELECT id FROM payroll_payment WHERE month_id=? AND delete_status=FALSE LIMIT 1",slip.get("id")).isEmpty())return false;
  }
  return rows("SELECT id FROM profit_share_settlement WHERE `month`=? AND status='SETTLED' AND delete_status=FALSE LIMIT 1",month).isEmpty();
 }
 private static LocalDateTime gapTime(Object value) {
  if(value==null)return null;
  return LocalDateTime.parse(value.toString().replace(' ','T'));
 }
 private static boolean inGap(LocalDateTime value,LocalDateTime from,LocalDateTime until) {
  return value!=null && !value.isBefore(from) && value.isBefore(until);
 }
 private String recoveryToken(String value,List<Map<String,Object>> candidates){
  StringBuilder data=new StringBuilder(value);
  for(Map<String,Object> c:candidates){data.append('|');for(String key:Arrays.asList("orderId","userId","status","confirmedAt","reasonCode","evidenceRef","evidenceKind","evidenceObservedAt"))data.append(key).append('=').append(c.get(key)).append(';');}
  return hash(data.toString());
 }
 public Map<String,Object> calculate(String value,Long employeeId,BigDecimal fixed,BigDecimal perOrder,boolean lock){
  YearMonth ym=month(value); if(ym.isBefore(YearMonth.of(2026,10)))throw new IllegalArgumentException("计提从2026年10月开始");
  BigDecimal base=PayrollAllocationEngine.money(fixed),unit=PayrollAllocationEngine.money(perOrder);
  List<Map<String,Object>> items=rows("SELECT o.id AS order_id,o.order_no,o.equipment_name,o.source_shop_name,o.platform_name,o.status,o.delete_status,f.confirmed_at,f.excluded,f.reason,f.evidence_kind,f.evidence_ref,f.reviewed_by,f.recorded_at FROM rental_order o JOIN payroll_order_confirmation f ON f.order_id=o.id WHERE f.user_id=? AND ((f.confirmed_at>=? AND f.confirmed_at<?) OR (f.excluded=TRUE AND f.confirmed_at IS NULL AND f.evidence_ref=?)) ORDER BY o.id"+(lock?" FOR UPDATE":""),employeeId,ym.atDay(1).atStartOfDay(),ym.plusMonths(1).atDay(1).atStartOfDay(),"review-month:"+value);
  int count=0;
  for(Map<String,Object> item:items){
   String reason=yes(item.get("excluded"))?"历史核对排除："+text(item.get("reason")):yes(item.get("deleteStatus"))?"订单已删除":"CANCELLED".equals(item.get("status"))?"订单已取消":!ELIGIBLE.contains(text(item.get("status")))?"订单未确认或状态异常":"";
   boolean included=reason.isEmpty();if(included)count++;
   item.put("evidenceSource",item.get("evidenceKind"));
   if("AUDIT".equals(item.get("evidenceKind"))){Map<String,Object> proof=new LinkedHashMap<>();proof.put("id",text(item.get("evidenceRef")).replace("audit-log:",""));proof.put("createTime",item.get("confirmedAt"));proof.put("action","确认状态日志");String evidenceReason=text(item.get("reason"));proof.put("operatorName",evidenceReason.contains("操作人：")?evidenceReason.substring(evidenceReason.indexOf("操作人：")+4):"未记录");proof.put("recordedStatus","CONFIRMED");item.put("evidence",Collections.singletonList(proof));}
   item.put("evidenceLabel","AUDIT".equals(item.get("evidenceKind"))?"确认日志":"MANUAL".equals(item.get("evidenceKind"))?"人工核对":"实时确认");item.put("included",included);item.put("exclusionReason",reason);item.put("perOrderAmount",unit);item.put("amount",included?unit:ZERO);item.put("userId",String.valueOf(employeeId));stringifyIds(item);
  }
  List<Map<String,Object>> historical=history(value,employeeId),unresolved=new ArrayList<>(),outsidePeriod=new ArrayList<>();
  for(Map<String,Object> h:historical){if("BEFORE_POLICY".equals(h.get("classification"))||"OTHER_MONTH".equals(h.get("classification")))outsidePeriod.add(h);else if(!Boolean.TRUE.equals(h.get("recorded")))unresolved.add(h);}
  BigDecimal commission=PayrollAllocationEngine.money(unit.multiply(BigDecimal.valueOf(count)));
  Map<String,Object> out=new LinkedHashMap<>();out.put("baseAmount",base);out.put("perOrderAmount",unit);out.put("orderCount",count);out.put("commissionAmount",commission);out.put("amount",PayrollAllocationEngine.money(base.add(commission)));out.put("items",items);out.put("unresolved",unresolved);out.put("outsidePeriod",outsidePeriod);
  out.put("calculationToken",hash(value+":"+employeeId+":"+base+":"+unit+":"+calculationBasis(items)+":"+calculationBasis(unresolved)));return out;
 }
 /** Display-only provenance must not invalidate saved payroll calculation tokens. */
 private List<Map<String,Object>> calculationBasis(List<Map<String,Object>> items){
  List<Map<String,Object>> result=new ArrayList<>();
  for(Map<String,Object> item:items){Map<String,Object> copy=new LinkedHashMap<>(item);copy.remove("sourceShopName");copy.remove("platformName");result.add(copy);}return result;
 }
 private void stringifyIds(Map<String,Object> item){for(String key:Arrays.asList("orderId","userId","id","reviewedBy"))if(item.get(key)!=null)item.put(key,item.get(key).toString());}
 public Map<String,Object> defaults(String value,Long userId){
  month(value);List<Map<String,Object>> found=rows("SELECT e.amount,c.base_amount,c.per_order_amount FROM payroll_employee e JOIN payroll_month m ON m.id=e.month_id LEFT JOIN payroll_compensation c ON c.employee_id=e.id WHERE e.user_id=? AND e.delete_status=FALSE AND m.delete_status=FALSE AND m.source_site='LOCAL' AND m.status='CONFIRMED' AND m.payroll_month<? ORDER BY m.payroll_month DESC,e.id DESC LIMIT 1",userId,value);
  Map<String,Object> out=new LinkedHashMap<>();out.put("baseAmount",ZERO);out.put("perOrderAmount",ZERO);
  if(!found.isEmpty()){Map<String,Object> f=found.get(0);out.put("baseAmount",f.get("baseAmount")==null?f.get("amount"):f.get("baseAmount"));out.put("perOrderAmount",f.get("perOrderAmount")==null?ZERO:f.get("perOrderAmount"));}return out;
 }
 public Map<String,Object> compensation(Long employeeId){List<Map<String,Object>> found=rows("SELECT * FROM payroll_compensation WHERE employee_id=?",employeeId);return found.isEmpty()?Collections.emptyMap():found.get(0);}
 public void saveCompensation(Long employeeId,Map<String,Object> c){jdbc.update("INSERT INTO payroll_compensation(employee_id,base_amount,per_order_amount,order_count,commission_amount,calculation_token) VALUES(?,?,?,?,?,?)",employeeId,c.get("baseAmount"),c.get("perOrderAmount"),c.get("orderCount"),c.get("commissionAmount"),c.get("calculationToken"));}
 public void clearDraft(Long monthId){jdbc.update("DELETE FROM payroll_compensation WHERE employee_id IN (SELECT id FROM payroll_employee WHERE month_id=?)",monthId);}
 public void snapshot(Long monthId,Long revision,Long userId,Map<String,Object> c){
  jdbc.update("INSERT INTO payroll_commission_revision(month_id,revision) VALUES(?,?) ON DUPLICATE KEY UPDATE revision=VALUES(revision)",monthId,revision);
  for(Object o:(List<?>)c.get("items")){Map<?,?> i=(Map<?,?>)o;jdbc.update("INSERT INTO payroll_commission_item(month_id,revision,user_id,order_id,order_no,equipment_name,confirmed_at,order_status,per_order_amount,amount,included,exclusion_reason) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",monthId,revision,userId,id(i.get("orderId")),i.get("orderNo"),i.get("equipmentName"),i.get("confirmedAt")==null?null:LocalDateTime.parse(i.get("confirmedAt").toString()),i.get("status"),i.get("perOrderAmount"),i.get("amount"),i.get("included"),i.get("exclusionReason"));}
 }
 public List<Map<String,Object>> snapshots(Long monthId,Long userId){List<Map<String,Object>> out=rows("SELECT order_id,order_no,equipment_name,confirmed_at,order_status AS status,user_id,per_order_amount,amount,included,exclusion_reason FROM payroll_commission_item WHERE month_id=? AND user_id=? AND revision=(SELECT revision FROM payroll_commission_revision WHERE month_id=?) ORDER BY order_id",monthId,userId,monthId);out.forEach(this::stringifyIds);return out;}
 public static String hash(String value){try{byte[] bytes=MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));StringBuilder out=new StringBuilder();for(byte b:bytes)out.append(String.format("%02x",b&255));return out.toString();}catch(Exception e){throw new IllegalStateException(e);}}
}
