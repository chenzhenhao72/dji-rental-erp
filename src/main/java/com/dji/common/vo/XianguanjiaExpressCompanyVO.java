package com.dji.common.vo;

import lombok.Data;

/**
 * 闲管家支持的快递公司（供本系统发货表单选择用，见 {@code XianguanjiaApiClient#listExpressCompanies}）。
 */
@Data
public class XianguanjiaExpressCompanyVO {
    /** 快递公司编码，闲管家"订单物流发货"接口 express_code 必须传这个值 */
    private String code;
    private String name;
    private String alias;
    private boolean hot;
}
