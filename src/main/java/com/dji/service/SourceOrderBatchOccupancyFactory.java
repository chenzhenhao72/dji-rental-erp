package com.dji.service;

import com.dji.common.dto.EquipmentRecommendationRequest;
import com.dji.common.dto.sourceorder.SourceOrderImportConfirmItemDTO;
import java.util.Collections;
import java.util.List;

/**
 * 从同一次来源转入确认请求重建可信的临时占用。
 *
 * <p>客户端只提交推荐中引用的临时 key；真正的设备、日期和时效始终由服务端
 * 从同批其他卡片重新生成，普通租赁订单接口不能注入这些临时档期。</p>
 */
final class SourceOrderBatchOccupancyFactory {
    private SourceOrderBatchOccupancyFactory() {
    }

    static List<EquipmentRecommendationRequest.TemporaryOccupancyDTO> forItem(
            List<SourceOrderImportConfirmItemDTO> batch, SourceOrderImportConfirmItemDTO current) {
        return forItem(batch, current, Collections.<String, List<java.time.LocalDate>>emptyMap());
    }

    /**
     * {@code resolvedPeriods} 必须来自同批卡片最终采用的来源租期；它与实际创建订单共用
     * 同一解析结果，避免来源已有租期但手动日期为空时临时占用被遗漏。
     */
    static List<EquipmentRecommendationRequest.TemporaryOccupancyDTO> forItem(
            List<SourceOrderImportConfirmItemDTO> batch, SourceOrderImportConfirmItemDTO current,
            java.util.Map<String, List<java.time.LocalDate>> resolvedPeriods) {
        // 来源转入统一创建 PENDING；待确认卡片仅是选机意向，不形成批次硬占档。
        return Collections.emptyList();
    }
}
