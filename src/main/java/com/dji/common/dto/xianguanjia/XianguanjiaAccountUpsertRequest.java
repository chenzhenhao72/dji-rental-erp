package com.dji.common.dto.xianguanjia;

import lombok.Data;

/**
 * 闲管家店铺账号新建/编辑请求。AppKey/AppSecret 走单独接口更新，避免明文跟着这个通用表单接口传来传去。
 */
@Data
public class XianguanjiaAccountUpsertRequest {
    /** 运营商户 ID（必填，店铺名称由商户档案派生）。 */
    private Long platformMerchantId;

    /** 商务对接模式商家ID，未开通留空 */
    private String merchantId;

    /** 是否启用（为空时创建接口默认 true，编辑接口不修改） */
    private Boolean enabled;

    /** 是否加入定时同步轮询（为空时创建接口默认 false，编辑接口不修改） */
    private Boolean syncEnabled;

    /** 兼容旧客户端字段；服务端固定关闭，ERP 订单仅由人工勾选转入 */
    private Boolean autoSyncRentalEnabled;
}
