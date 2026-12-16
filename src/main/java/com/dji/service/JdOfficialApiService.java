package com.dji.service;

import com.dji.config.JdProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

/**
 * 京东物流开放平台 API（Phase 2）。
 * 申请通过后配置 jd.official-api.* 并实现 queryTrack，可替换 Playwright 侧车。
 *
 * @see <a href="https://api.jdl.com/jd/tracking/query">京东物流轨迹查询</a>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class JdOfficialApiService {

    private final JdProperties jdProperties;

    public boolean isEnabled() {
        JdProperties.OfficialApi cfg = jdProperties.getOfficialApi();
        return cfg != null && cfg.isEnabled()
                && cfg.getAppKey() != null && !cfg.getAppKey().isEmpty()
                && cfg.getAppSecret() != null && !cfg.getAppSecret().isEmpty();
    }

    /**
     * 调用官方 API 查询轨迹。当前为占位实现，待开放平台凭证到位后补全签名与解析逻辑。
     */
    public Map<String, Object> queryTrack(String trackingNo) {
        if (!isEnabled()) {
            Map<String, Object> err = new HashMap<>();
            err.put("success", false);
            err.put("message", "京东官方 API 未启用");
            return err;
        }
        log.warn("JdOfficialApiService.queryTrack not implemented yet for {}", trackingNo);
        Map<String, Object> err = new HashMap<>();
        err.put("success", false);
        err.put("message", "京东官方 API 待实现，请继续使用 Playwright 弹窗验证");
        return err;
    }
}
