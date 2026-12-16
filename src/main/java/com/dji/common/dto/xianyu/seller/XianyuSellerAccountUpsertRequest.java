package com.dji.common.dto.xianyu.seller;

import lombok.Data;

/**
 * 闲鱼卖家账号新建/编辑请求（名称/启用/定时同步；Cookie 走单独接口更新）。
 */
@Data
public class XianyuSellerAccountUpsertRequest {
    /** 运营商户 ID（必填，账号名称由商户档案派生）。 */
    private Long platformMerchantId;

    /** 是否启用（为空时创建接口默认 true，编辑接口不修改） */
    private Boolean enabled;

    /** 是否加入定时同步轮询（为空时创建接口默认 false，编辑接口不修改） */
    private Boolean syncEnabled;

    /** 兼容旧客户端字段；服务端固定关闭，ERP 订单仅由人工勾选转入 */
    private Boolean autoSyncRentalEnabled;
}
