package com.dji.common.dto.xianyu.seller;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/**
 * 卖家订单列表项买家信息。
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class SoldOrderBuyerInfo {
    private String buyerId;
    private String userNick;
    /** 收件人姓名（可能按 isPrivacy 脱敏，如 陈**） */
    private String name;
    /** 收件人手机号（可能脱敏） */
    private String phone;
    /** 收件地址 */
    private String address;
    /** 是否隐私脱敏 */
    private String isPrivacy;
    private String userIcon;
}
