package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 闲鱼卖家账号（支持多店铺/多账号同步）。
 *
 * <p>每个账号独立保存 Cookie、启用状态与定时同步开关；定时任务遍历所有
 * enabled=true 且 syncEnabled=true 的账号，各自独立增量同步，互不影响。
 * ERP 租赁订单由运营人员在来源订单台账中手动转入。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("xianyu_seller_account")
public class XianyuSellerAccount extends BasePojo {

    /** 关联运营商户 ID；账号展示名称由商户档案派生。 */
    private String benefitItemIdsJson;
    private Long platformMerchantId;

    /** 账号/店铺名称冗余快照，始终由关联商户名称自动写入。 */
    private String name;

    /** 卖家中心 Cookie（敏感信息，接口返回时需脱敏） */
    private String cookie;

    /** Cookie 最近更新时间 */
    private LocalDateTime cookieUpdatedTime;

    /**
     * 上游会话诊断指纹（仅保存 SHA-256，不保存 cookie2 原值）。
     * cookie2 不能可靠代表卖家主体，故该字段仅用于诊断，不参与账号唯一性判定。
     */
    private String sessionIdentityHash;

    /** 当前 Cookie 会话状态：UNKNOWN / VALID / EXPIRED / ERROR。 */
    private String sessionStatus;

    /** 最近一次会话验证或卖家接口成功/失败的时间。 */
    private LocalDateTime sessionCheckedTime;

    /** 会话诊断错误分类（不保存 Cookie、Token 或完整上游响应）。 */
    private String sessionErrorCode;

    /** 是否启用该账号（停用后不参与手动/定时同步） */
    private Boolean enabled;

    /** 是否加入定时同步轮询 */
    private Boolean syncEnabled;

    /** 定时拉取成功后是否自动把未关联快照转成 ERP 租赁订单 */
    private Boolean autoSyncRentalEnabled;

    /** 最近一次同步时间（手动或定时） */
    private LocalDateTime lastSyncTime;

    /** 最近一次同步是否成功 */
    private Boolean lastSyncSuccess;

    /** 最近一次同步结果/错误信息摘要 */
    private String lastSyncMessage;
}
