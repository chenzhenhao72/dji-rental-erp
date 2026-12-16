package com.dji.common.vo;

import com.dji.entity.XianguanjiaSenderAddress;
import lombok.Data;

import java.util.List;

/**
 * 供本系统"发货"表单查询：这张租赁订单如果来自闲管家店铺，返回可选的快递公司 + 发货地址。
 * 不是闲管家来源的订单，Controller 层直接返回 linked=false，这个类都用不上。
 */
@Data
public class XianguanjiaShipOptionsVO {
    private List<XianguanjiaExpressCompanyVO> companies;
    /** 该店铺维护的发货地址列表；店铺还没配任何地址时是空列表——发货就不传寄件人信息，退回闲管家后台默认地址那条路 */
    private List<XianguanjiaSenderAddress> addresses;
}
