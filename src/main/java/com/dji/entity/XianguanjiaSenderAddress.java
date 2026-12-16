package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 闲管家发货地址（按店铺维护，一个店铺可以挂多个，比如"广州仓"/"北京仓"）。
 *
 * <p>发货时选一个传给闲管家"订单物流发货"接口的寄件人信息（ship_name/ship_mobile/
 * ship_prov_name/ship_city_name/ship_area_name/ship_address），不依赖运营记得去
 * 闲管家后台配置默认发货地址——那边只能配一个，多仓库场景不够用。</p>
 *
 * <p>不含敏感信息（不是密钥/密码），接口可以直接把整个实体返回给前端，不用额外脱敏。</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("xianguanjia_sender_address")
public class XianguanjiaSenderAddress extends BasePojo {

    /** 归属闲管家店铺ID */
    private Long accountId;

    /** 备注名，比如"广州仓"/"北京仓"，发货下拉里显示用 */
    private String label;

    private String contactName;
    private String contactMobile;
    private String provName;
    private String cityName;
    private String areaName;
    private String address;

    /** 是否该店铺的默认发货地址（同店铺内只有一个，设置新默认时服务层负责把旧的清掉） */
    private Boolean isDefault;

    private Integer sort;
    private Boolean enabled;
}
