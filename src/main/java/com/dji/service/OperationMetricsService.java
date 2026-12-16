package com.dji.service;

import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

@Slf4j
@Service
public class OperationMetricsService {

    private static final long SLOW_SQL_THRESHOLD_MS = 1000L;
    private static final int TASK_KEEP_HOURS = 24;
    private static final int MAX_ALERT_COUNT = 200;
    private static final int MAX_SLOW_SQL_COUNT = 500;
    private static final double TASK_FAIL_RATIO_ALERT = 0.3d;

    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final Map<String, ApiMetric> apiMetrics = new ConcurrentHashMap<>();
    private final Map<String, TaskMetric> taskMetrics = new ConcurrentHashMap<>();
    private final Deque<SlowSqlRecord> slowSqlRecords = new ConcurrentLinkedDeque<>();
    private final Deque<AlertRecord> alertRecords = new ConcurrentLinkedDeque<>();

    public void recordApiCall(String method, String api, boolean success, long costMs) {
        if (api == null || method == null) {
            return;
        }
        String key = normalizeMethod(method) + " " + api;
        ApiMetric metric = apiMetrics.computeIfAbsent(key, k -> {
            ApiMetric am = new ApiMetric();
            am.setMethod(normalizeMethod(method));
            am.setApi(api);
            return am;
        });
        metric.record(success, costMs);

        if (!success && metric.getTotalCalls() >= 10) {
            double failRate = metric.getFailCalls() * 1.0 / metric.getTotalCalls();
            if (failRate >= TASK_FAIL_RATIO_ALERT) {
                pushAlert("WARN", "接口告警", "接口" + key + " 失败率超阈值：" + String.format("%.2f", failRate * 100) + "%");
            }
        }
    }

    public void recordTaskExecution(String taskName, boolean success, long costMs, String message) {
        if (taskName == null) {
            return;
        }
        TaskMetric metric = taskMetrics.computeIfAbsent(taskName, k -> {
            TaskMetric tm = new TaskMetric();
            tm.setTaskName(taskName);
            return tm;
        });
        metric.record(success, costMs, message);
        if (!success) {
            pushAlert("ERROR", "任务告警", "任务[" + taskName + "]失败：" + safeText(message));
        }
    }

    public void recordSlowSql(String statementId, String sql, long costMs) {
        if (costMs < SLOW_SQL_THRESHOLD_MS) {
            return;
        }
        SlowSqlRecord record = new SlowSqlRecord();
        record.setStatementId(statementId == null ? "unknown" : statementId);
        record.setSql(normalizeSql(sql));
        record.setCostMs(costMs);
        record.setAt(System.currentTimeMillis());

        synchronized (slowSqlRecords) {
            slowSqlRecords.addFirst(record);
            while (slowSqlRecords.size() > MAX_SLOW_SQL_COUNT) {
                slowSqlRecords.removeLast();
            }
        }
        pushAlert("WARN", "慢SQL告警", "慢SQL：" + record.getStatementId() + "，耗时 " + costMs + "ms");
    }

    public Map<String, Object> getOverview() {
        Map<String, Object> data = new LinkedHashMap<>();
        Map<String, Object> summary = new HashMap<>();
        long totalCalls = 0L;
        long totalSuccess = 0L;
        long totalFail = 0L;
        long totalCost = 0L;

        for (ApiMetric metric : apiMetrics.values()) {
            totalCalls += metric.getTotalCalls();
            totalSuccess += metric.getSuccessCalls();
            totalFail += metric.getFailCalls();
            totalCost += metric.getTotalCostMs();
        }

        summary.put("totalCalls", totalCalls);
        summary.put("successCalls", totalSuccess);
        summary.put("failCalls", totalFail);
        summary.put("successRate", totalCalls == 0 ? 100d : (double) totalSuccess * 100d / totalCalls);
        summary.put("avgLatencyMs", totalCalls == 0 ? 0L : totalCost / totalCalls);

        data.put("samplingTime", nowText());
        data.put("summary", summary);
        data.put("apiMetrics", getApiMetrics(20));
        data.put("taskMetrics", getTaskMetrics());
        data.put("slowSqlTop", getSlowSqlTop20());
        data.put("alerts", getAlerts(100));

        Map<String, Integer> counters = new HashMap<>();
        counters.put("apiCount", apiMetrics.size());
        counters.put("taskCount", taskMetrics.size());
        counters.put("slowSqlCount", slowSqlRecords.size());
        counters.put("alertCount", alertRecords.size());
        data.put("counters", counters);

        return data;
    }

    public List<ApiMetric> getApiMetrics(int top) {
        List<ApiMetric> list = new ArrayList<>();
        for (ApiMetric metric : apiMetrics.values()) {
            list.add(metric.snapshot());
        }
        list.sort((a, b) -> Long.compare(b.getTotalCalls(), a.getTotalCalls()));
        int size = top <= 0 || top > list.size() ? list.size() : top;
        return list.subList(0, size);
    }

    public List<TaskMetric> getTaskMetrics() {
        List<TaskMetric> list = new ArrayList<>();
        for (TaskMetric metric : taskMetrics.values()) {
            list.add(metric.snapshot());
        }
        list.sort((a, b) -> Long.compare(b.getTotalCalls(), a.getTotalCalls()));
        return list;
    }

    public List<SlowSqlRecord> getSlowSqlTop20() {
        List<SlowSqlRecord> list = new ArrayList<>();
        synchronized (slowSqlRecords) {
            list.addAll(slowSqlRecords);
        }
        list.sort((a, b) -> Long.compare(b.getCostMs(), a.getCostMs()));
        return list.size() <= 20 ? list : list.subList(0, 20);
    }

    public List<AlertRecord> getAlerts(int top) {
        List<AlertRecord> list = new ArrayList<>();
        synchronized (alertRecords) {
            list.addAll(alertRecords);
        }
        int size = top <= 0 || top > list.size() ? list.size() : top;
        return list.subList(0, size);
    }

    public byte[] exportSnapshotCsv(String type) {
        String target = safeText(type).toLowerCase();
        StringBuilder sb = new StringBuilder();
        if ("api".equals(target)) {
            buildApiCsv(sb);
        } else if ("task".equals(target) || "tasks".equals(target)) {
            buildTaskCsv(sb);
        } else if ("slowsql".equals(target) || "slow-sql".equals(target)) {
            buildSlowSqlCsv(sb);
        } else {
            buildAllCsv(sb);
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    @Scheduled(fixedDelay = 300000)
    public void cleanup() {
        long expire = System.currentTimeMillis() - TASK_KEEP_HOURS * 3600_000L;
        for (Map.Entry<String, ApiMetric> entry : apiMetrics.entrySet()) {
            if (entry.getValue().getLastSeenAt() < expire) {
                apiMetrics.remove(entry.getKey());
            }
        }
        for (Map.Entry<String, TaskMetric> entry : taskMetrics.entrySet()) {
            if (entry.getValue().getLastRunAt() < expire) {
                taskMetrics.remove(entry.getKey());
            }
        }
        synchronized (slowSqlRecords) {
            while (!slowSqlRecords.isEmpty() && slowSqlRecords.peekLast().getAt() < expire) {
                slowSqlRecords.pollLast();
            }
        }
        synchronized (alertRecords) {
            while (!alertRecords.isEmpty() && alertRecords.peekLast().getAt() < expire) {
                alertRecords.pollLast();
            }
        }
    }

    private void pushAlert(String level, String source, String message) {
        AlertRecord alert = new AlertRecord();
        alert.setLevel(level);
        alert.setSource(source);
        alert.setMessage(message);
        alert.setAt(System.currentTimeMillis());
        synchronized (alertRecords) {
            alertRecords.addFirst(alert);
            while (alertRecords.size() > MAX_ALERT_COUNT) {
                alertRecords.removeLast();
            }
        }
    }

    private void buildApiCsv(StringBuilder sb) {
        sb.append("\uFEFF接口,方法,总请求,成功,失败,成功率(%),平均耗时(ms),最大耗时(ms),最近耗时(ms),最后命中\n");
        for (ApiMetric metric : getApiMetrics(200)) {
            sb.append(escapeCsv(metric.getApi())).append(',')
                    .append(escapeCsv(metric.getMethod())).append(',')
                    .append(metric.getTotalCalls()).append(',')
                    .append(metric.getSuccessCalls()).append(',')
                    .append(metric.getFailCalls()).append(',')
                    .append(String.format("%.2f", metric.getSuccessRate())).append(',')
                    .append(metric.getAvgLatencyMs()).append(',')
                    .append(metric.getMaxCostMs()).append(',')
                    .append(metric.getLastCostMs()).append(',')
                    .append(nowText(metric.getLastSeenAt())).append('\n');
        }
    }

    private void buildTaskCsv(StringBuilder sb) {
        sb.append("\uFEFF任务,总次数,成功,失败,成功率(%),平均耗时(ms),上次耗时(ms),最后执行时间,最近原因\n");
        for (TaskMetric metric : getTaskMetrics()) {
            sb.append(escapeCsv(metric.getTaskName())).append(',')
                    .append(metric.getTotalCalls()).append(',')
                    .append(metric.getSuccessCalls()).append(',')
                    .append(metric.getFailCalls()).append(',')
                    .append(String.format("%.2f", metric.getSuccessRate())).append(',')
                    .append(metric.getAvgLatencyMs()).append(',')
                    .append(metric.getLastCostMs()).append(',')
                    .append(nowText(metric.getLastRunAt())).append(',')
                    .append(escapeCsv(metric.getLastMessage())).append('\n');
        }
    }

    private void buildSlowSqlCsv(StringBuilder sb) {
        sb.append("\uFEFF时间,耗时(ms),Statement,SQL\n");
        for (SlowSqlRecord record : getSlowSqlTop20()) {
            sb.append(nowText(record.getAt())).append(',')
                    .append(record.getCostMs()).append(',')
                    .append(escapeCsv(record.getStatementId())).append(',')
                    .append(escapeCsv(record.getSql())).append('\n');
        }
    }

    private void buildAllCsv(StringBuilder sb) {
        Map<String, Object> overview = getOverview();
        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) overview.get("summary");
        @SuppressWarnings("unchecked")
        Map<String, Integer> counters = (Map<String, Integer>) overview.get("counters");

        sb.append("# 运维监控快照\n");
        sb.append("采样时间,").append(nowText()).append('\n');
        sb.append("总请求,成功,失败,成功率(%),平均耗时(ms)\n");
        sb.append(summary.get("totalCalls")).append(',')
                .append(summary.get("successCalls")).append(',')
                .append(summary.get("failCalls")).append(',')
                .append(String.format("%.2f", summary.get("successRate"))).append(',')
                .append(summary.get("avgLatencyMs")).append("\n\n");

        sb.append("# 接口Top20\n");
        buildApiCsv(sb);
        sb.append("\n");

        sb.append("# 任务统计\n");
        buildTaskCsv(sb);
        sb.append("\n");

        sb.append("# 慢SQL Top20\n");
        buildSlowSqlCsv(sb);
        sb.append('\n');

        sb.append("# 告警清单\n");
        sb.append("级别,来源,消息,时间\n");
        for (AlertRecord alert : getAlerts(100)) {
            sb.append(escapeCsv(alert.getLevel())).append(',')
                    .append(escapeCsv(alert.getSource())).append(',')
                    .append(escapeCsv(alert.getMessage())).append(',')
                    .append(nowText(alert.getAt())).append('\n');
        }
        sb.append("接口数,任务数,慢SQL数,告警数\n")
                .append(counters.get("apiCount")).append(',')
                .append(counters.get("taskCount")).append(',')
                .append(counters.get("slowSqlCount")).append(',')
                .append(counters.get("alertCount")).append('\n');
    }

    private static String normalizeMethod(String method) {
        return method == null ? "GET" : method.toUpperCase();
    }

    private static String normalizeSql(String sql) {
        if (sql == null) return "";
        String plain = sql.replaceAll("\\s+", " ").trim();
        return plain.length() > 800 ? plain.substring(0, 800) + "..." : plain;
    }

    private static String safeText(String text) {
        return text == null ? "" : text;
    }

    /**
     * 运维监控的时间一律按北京时间显示。
     * 服务器在境外，容器默认 UTC；虽然部署时已经统一设了 TZ，
     * 但这里显式写死——万一哪次漏了 TZ，运维面板的时间对不上是最难发现的那种错。
     */
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static String nowText() {
        return LocalDateTime.now(ZONE).format(TS_FMT);
    }

    private static String nowText(long millis) {
        return LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(millis), ZONE).format(TS_FMT);
    }

    private static String escapeCsv(String v) {
        String src = v == null ? "" : v;
        if (src.contains(",") || src.contains("\"") || src.contains("\n") || src.contains("\r")) {
            return "\"" + src.replace("\"", "\"\"") + "\"";
        }
        return src;
    }

    @Data
    public static class ApiMetric {
        private String method;
        private String api;
        private long totalCalls;
        private long successCalls;
        private long failCalls;
        private long totalCostMs;
        private long maxCostMs;
        private long lastCostMs;
        private long lastSeenAt;

        public synchronized void record(boolean success, long costMs) {
            totalCalls++;
            if (success) {
                successCalls++;
            } else {
                failCalls++;
            }
            totalCostMs += costMs;
            lastCostMs = costMs;
            lastSeenAt = System.currentTimeMillis();
            if (costMs > maxCostMs) {
                maxCostMs = costMs;
            }
        }

        public synchronized ApiMetric snapshot() {
            ApiMetric copy = new ApiMetric();
            copy.setMethod(method);
            copy.setApi(api);
            copy.setTotalCalls(totalCalls);
            copy.setSuccessCalls(successCalls);
            copy.setFailCalls(failCalls);
            copy.setTotalCostMs(totalCostMs);
            copy.setMaxCostMs(maxCostMs);
            copy.setLastCostMs(lastCostMs);
            copy.setLastSeenAt(lastSeenAt);
            return copy;
        }

        public synchronized long getAvgLatencyMs() {
            if (totalCalls == 0) return 0L;
            return totalCostMs / totalCalls;
        }

        public synchronized double getSuccessRate() {
            if (totalCalls == 0) return 100d;
            return successCalls * 100d / totalCalls;
        }

        public synchronized long getTotalCostMs() {
            return totalCostMs;
        }
    }

    @Data
    public static class TaskMetric {
        private String taskName;
        private long totalCalls;
        private long successCalls;
        private long failCalls;
        private long totalCostMs;
        private long lastRunAt;
        private long lastCostMs;
        private String lastMessage;

        public synchronized void record(boolean success, long costMs, String message) {
            totalCalls++;
            if (success) {
                successCalls++;
            } else {
                failCalls++;
                lastMessage = safeText(message);
            }
            totalCostMs += costMs;
            lastCostMs = costMs;
            lastRunAt = System.currentTimeMillis();
        }

        public synchronized TaskMetric snapshot() {
            TaskMetric copy = new TaskMetric();
            copy.setTaskName(taskName);
            copy.setTotalCalls(totalCalls);
            copy.setSuccessCalls(successCalls);
            copy.setFailCalls(failCalls);
            copy.setTotalCostMs(totalCostMs);
            copy.setLastRunAt(lastRunAt);
            copy.setLastCostMs(lastCostMs);
            copy.setLastMessage(lastMessage);
            return copy;
        }

        public synchronized long getAvgLatencyMs() {
            if (totalCalls == 0) return 0L;
            return totalCostMs / totalCalls;
        }

        public synchronized double getSuccessRate() {
            if (totalCalls == 0) return 100d;
            return successCalls * 100d / totalCalls;
        }
    }

    @Data
    public static class SlowSqlRecord {
        private String statementId;
        private String sql;
        private long costMs;
        private long at;
    }

    @Data
    public static class AlertRecord {
        private String level;
        private String source;
        private String message;
        private long at;
    }
}
