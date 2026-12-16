package com.dji.common.vo;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import java.util.List;

@Data
@ApiModel(description = "运营计划")
public class OpsPlanVO {

    @ApiModelProperty("寄出待办列表")
    private List<OpsPlanItemVO> toShip;

    @ApiModelProperty("寄回待办列表")
    private List<OpsPlanItemVO> toReturn;

    @ApiModelProperty("寄出逾期数量")
    private int toShipOverdueCount;

    @ApiModelProperty("寄回逾期数量")
    private int toReturnOverdueCount;

    @ApiModelProperty("送达待办列表")
    private List<OpsPlanItemVO> toDeliver;

    @ApiModelProperty("完结待办列表")
    private List<OpsPlanItemVO> toComplete;

    @ApiModelProperty("送达逾期数量")
    private int toDeliverOverdueCount;

    @ApiModelProperty("完结逾期数量")
    private int toCompleteOverdueCount;
}
