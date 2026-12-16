package com.dji.common.dto;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

/**
 * 身份证人工核验免押：牛牛免押走不通/客户不愿授权时的替代方案。
 */
@Data
@ApiModel(description = "身份证核验免押")
public class IdCardWaiveDTO {

    @ApiModelProperty("客户身份证号（18位，末位可以是数字或 X）")
    private String idCardNo;
}
