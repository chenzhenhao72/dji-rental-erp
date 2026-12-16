package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.config.JdProperties;
import com.dji.entity.LogisticsTrack;
import com.dji.repository.LogisticsTrackRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
@RequiredArgsConstructor
public class JdLogisticsService {

    private static final String COMPANY_CODE = "JD";
    private static final String COMPANY_NAME = "京东物流";
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final LogisticsTrackRepository logisticsTrackRepository;
    private final JdOfficialApiService jdOfficialApiService;
    private final JdProperties jdProperties;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * 生成京东物流公开查询页 URL，供运营在浏览器完成滑块后手动复制 JSON。
     */
    public Map<String, Object> createTrackUrl(String trackingNo) {
        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        result.put("url", jdProperties.getSearchUrl() + trackingNo);
        result.put("trackingNo", trackingNo);
        return result;
    }

    /**
     * 查询京东轨迹：优先官方 API（若已启用），否则读本地库。
     */
    public Map<String, Object> queryTracks(String trackingNo) {
        if (jdOfficialApiService.isEnabled()) {
            Map<String, Object> official = jdOfficialApiService.queryTrack(trackingNo);
            if (Boolean.TRUE.equals(official.get("success"))) {
                return official;
            }
        }
        return queryLocalTracks(trackingNo);
    }

    /**
     * 查询本地已入库的京东轨迹，返回与顺丰 TrackDialog 兼容的结构。
     */
    public Map<String, Object> queryLocalTracks(String trackingNo) {
        LambdaQueryWrapper<LogisticsTrack> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(LogisticsTrack::getTrackingNo, trackingNo)
               .eq(LogisticsTrack::getCompanyCode, COMPANY_CODE)
               .orderByAsc(LogisticsTrack::getScanTime);
        List<LogisticsTrack> tracks = logisticsTrackRepository.selectList(wrapper);

        Map<String, Object> result = new HashMap<>();
        result.put("mailNo", trackingNo);

        if (tracks.isEmpty()) {
            result.put("success", false);
            result.put("message", "暂无轨迹，请先完成滑块验证");
            result.put("routes", Collections.emptyList());
            result.put("source", "none");
            return result;
        }

        List<Map<String, String>> routes = new ArrayList<>();
        for (LogisticsTrack track : tracks) {
            Map<String, String> route = new HashMap<>();
            route.put("remark", track.getDescription() != null ? track.getDescription() : "");
            route.put("acceptTime", track.getScanTime() != null ? track.getScanTime().format(FMT) : "");
            route.put("acceptAddress", track.getLocation() != null ? track.getLocation() : "");
            routes.add(route);
        }

        result.put("success", true);
        result.put("routes", routes);
        result.put("source", "local");
        return result;
    }

    /**
     * 解析京东 trackNoPin JSON 并入库。
     *
     * @param expectedTrackingNo 若非空，则校验 rawWaybillCode 与之匹配
     */
    public ImportResult importTraceFromJson(String jsonStr, Long orderId, String expectedTrackingNo) {
        if (jsonStr == null || jsonStr.trim().isEmpty()) {
            return ImportResult.fail("JSON 数据为空");
        }
        try {
            JsonNode root = objectMapper.readTree(jsonStr);
            JsonNode objList = root.get("obj");
            if (objList == null || !objList.isArray() || objList.size() == 0) {
                return ImportResult.fail("JSON 格式不正确：缺少 obj 数组");
            }

            List<LogisticsTrack> toInsert = new ArrayList<>();
            String trackingNo = null;

            for (JsonNode waybillNode : objList) {
                trackingNo = waybillNode.has("rawWaybillCode")
                        ? waybillNode.get("rawWaybillCode").asText() : null;

                JsonNode categoryList = waybillNode.get("traceAllVoList");
                if (categoryList == null || !categoryList.isArray()) continue;

                for (JsonNode categoryNode : categoryList) {
                    String categoryName = categoryNode.has("categoryName")
                            ? categoryNode.get("categoryName").asText() : "";

                    JsonNode traceList = categoryNode.get("traceVoList");
                    if (traceList == null || !traceList.isArray()) continue;

                    for (JsonNode trace : traceList) {
                        String operateMessage = trace.has("operateMessage") ? trace.get("operateMessage").asText() : "";
                        long operateTime = trace.has("operateTime") ? trace.get("operateTime").asLong() : 0;
                        String category = String.valueOf(trace.has("category") ? trace.get("category").asInt() : 0);

                        String operateSite = "";
                        JsonNode ext = trace.get("extension");
                        if (ext != null && ext.has("operateSite")) {
                            operateSite = ext.get("operateSite").asText("");
                        }

                        LogisticsTrack entity = new LogisticsTrack();
                        entity.setTrackingNo(trackingNo);
                        entity.setOrderId(orderId);
                        entity.setCompanyCode(COMPANY_CODE);
                        entity.setCompanyName(COMPANY_NAME);
                        entity.setLocation(operateSite);
                        entity.setDescription(operateMessage);
                        entity.setStatus(mapJdCategory(category, categoryName));
                        if (operateTime > 0) {
                            entity.setScanTime(Instant.ofEpochMilli(operateTime)
                                    .atZone(ZoneId.of("Asia/Shanghai"))
                                    .toLocalDateTime());
                        }
                        toInsert.add(entity);
                    }
                }
            }

            if (toInsert.isEmpty()) {
                return ImportResult.fail("未解析到有效轨迹节点");
            }
            if (trackingNo == null || trackingNo.isEmpty()) {
                return ImportResult.fail("未解析到运单号");
            }
            if (expectedTrackingNo != null && !expectedTrackingNo.trim().isEmpty()
                    && !expectedTrackingNo.trim().equalsIgnoreCase(trackingNo.trim())) {
                return ImportResult.fail("运单号不匹配：期望 " + expectedTrackingNo + "，实际 " + trackingNo);
            }

            LambdaQueryWrapper<LogisticsTrack> delWrapper = new LambdaQueryWrapper<>();
            delWrapper.eq(LogisticsTrack::getTrackingNo, trackingNo)
                      .eq(LogisticsTrack::getCompanyCode, COMPANY_CODE);
            logisticsTrackRepository.delete(delWrapper);

            for (LogisticsTrack entity : toInsert) {
                logisticsTrackRepository.insert(entity);
            }
            return ImportResult.ok(toInsert.size(), trackingNo);
        } catch (Exception e) {
            return ImportResult.fail("JSON 解析失败：" + e.getMessage());
        }
    }

    private String mapJdCategory(String category, String categoryName) {
        String safeName = categoryName == null ? "" : categoryName;
        switch (category) {
            case "2000":
            case "2010":
                return "COLLECTED";
            case "3000":
                return "IN_TRANSIT";
            case "3030":
            case "3040":
                return "DELIVERING";
            case "4000":
                return LogisticsAutoAdvanceService.hasReceiptConflict(safeName)
                        ? "IN_TRANSIT" : "SIGNED";
            default:
                if (LogisticsAutoAdvanceService.looksSigned(safeName)) return "SIGNED";
                if (safeName.contains("派送")) return "DELIVERING";
                if (safeName.contains("揽件") || safeName.contains("收件")) return "COLLECTED";
                return "IN_TRANSIT";
        }
    }

    public static class ImportResult {
        public final boolean success;
        public final int count;
        public final String trackingNo;
        public final String message;

        private ImportResult(boolean success, int count, String trackingNo, String message) {
            this.success = success;
            this.count = count;
            this.trackingNo = trackingNo;
            this.message = message;
        }

        public static ImportResult ok(int count, String trackingNo) {
            return new ImportResult(true, count, trackingNo, "success");
        }

        public static ImportResult fail(String message) {
            return new ImportResult(false, 0, null, message);
        }
    }
}
