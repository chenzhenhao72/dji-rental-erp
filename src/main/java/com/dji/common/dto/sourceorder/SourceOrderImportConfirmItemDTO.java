package com.dji.common.dto.sourceorder;

import lombok.Data;
import java.math.BigDecimal;
import java.util.Map;
import com.dji.common.dto.EquipmentRecommendationSelectionDTO;

/** 一个订单号的预览确认结果。 */
@Data
public class SourceOrderImportConfirmItemDTO {
    private String orderNo;
    private Long sellerSnapshotId;
    private Long xianguanjiaSnapshotId;
    /** 当前由哪个来源发起转入：SELLER / XIANGUANJIA。 */
    private String primarySourceType;
    /** 服务端以来源快照更新时间生成；过期时要求重新预览。 */
    private String previewVersion;
    /** 同时存在闲管家来源时，明确选择是否建立关联并启用其发货链路。 */
    private Boolean linkXianguanjia;
    /** 冲突字段选择：amount / rentalPeriod / receiver，值为 SELLER 或 XIANGUANJIA；标题始终优先卖家订单。 */
    private Map<String, String> fieldSelections;
    /** 卖家来源未提供可验证金额拆分时，由运营确认的租金；绝不填写为运费。 */
    private BigDecimal manualRentalFee;
    /** 两个来源均无有效租期时由运营手工填写。 */
    private String manualStartDate;
    private String manualEndDate;
    /** 运营商户必须显式提交；服务端以商户档案覆盖名称、费率及归属。 */
    private Long platformMerchantId;
    /** 本次订单采用的免押商户；可属于牛牛、身份证或其他已配置的免押平台。 */
    private Long depositPlatformMerchantId;
    /** 已筛选并确认的牛牛订单快照。 */
    private Long niuniuSnapshotId;
    /** 创建订单的可用设备。 */
    private Long equipmentId;
    private Integer sendEstimateDays;
    private Integer returnEstimateDays;
    /** 履约方式：EXPRESS-邮寄，SELF-自提；未传时服务端按邮寄处理。 */
    private String pickupMethod;
    /** 用户点击“采用推荐”后提交；服务端按最新档期重新复核并保存需要的直发计划。 */
    private EquipmentRecommendationSelectionDTO equipmentRecommendation;
    /** 人工资料优先，仅补全来源订单缺失字段。 */
    private String customerName;
    private String customerMobile;
    private String customerIdCard;
    private String customerAddress;
}
