package com.dji.common.vo;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

@Data
@ApiModel("归还信息")
public class ReturnInfoVO {
    @ApiModelProperty("租期结束日期")
    private String endDate;

    @ApiModelProperty("归还截止日期（endDate+1）")
    private String returnDeadline;

    @ApiModelProperty("归还截止描述")
    private String returnDeadlineDesc;

    @ApiModelProperty("快递归还说明")
    private String expressReturnDesc;

    @ApiModelProperty("自提归还说明")
    private String selfPickupDesc;

    @ApiModelProperty("收货人")
    private String consignee;

    @ApiModelProperty("联系电话")
    private String phone;

    @ApiModelProperty("收货地址")
    private String address;

    @ApiModelProperty("备注")
    private String notes;
}
