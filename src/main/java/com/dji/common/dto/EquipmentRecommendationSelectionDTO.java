package com.dji.common.dto;

import lombok.Data;

/** 保存订单时携带的推荐交接选择；服务端会重新计算，客户端不能自行指定任意前后订单。 */
@Data
public class EquipmentRecommendationSelectionDTO {
    private Long equipmentId;
    private Long previousOrderId;
    private Long nextOrderId;
    /** 批量转入时尚未落库的相邻卡片键；服务端只接受由本批次重建出的可信临时占用。 */
    private String previousTemporaryKey;
    private String nextTemporaryKey;
    private Boolean previousDirectShip;
    private Boolean nextDirectShip;
    private Integer previousTransportDays;
    private Integer nextTransportDays;
}
