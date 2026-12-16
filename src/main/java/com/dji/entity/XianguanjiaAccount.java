package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 闲管家店铺账号（支持多店铺，各自独立的 AppKey/AppSecret + 同步开关）。
 *
 * <p>闲管家是闲鱼卖家订单管理 SaaS 的正规开放 API 接入方式，跟旧的
 * {@link XianyuSellerAccount}（浏览器 Cookie 抓取）是两条并列的订单来源通道，
 * 互不影响：Cookie 抓取那套作为备用方案继续保留，闲管家 API 是正式方案。</p>
 *
 * <p>appKey/appSecret 落库前必须经 {@code CredentialCipherService} 加密，
 * 接口对外返回时只显示是否已配置，不回显明文。</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("xianguanjia_account")
public class XianguanjiaAccount extends BasePojo {

    /** 关联运营商户 ID；店铺展示名称由商户档案派生。 */
    private Long platformMerchantId;

    /** 店铺名称冗余快照，始终由关联商户名称自动写入。 */
    private String name;

    /** 闲管家 AppKey（密文，v1:base64 格式，见 CredentialCipherService） */
    private String appKeyCiphertext;

    /** 闲管家 AppSecret（密文） */
    private String appSecretCiphertext;

    /**
     * 商务对接模式下签名可能需要额外带上商家 ID；未开通该模式留空即可，
     * 签名时若为空则不拼接进签名串。
     */
    private String merchantId;

    /** 是否启用该店铺（停用后不参与手动/定时同步） */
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
