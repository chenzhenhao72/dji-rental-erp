package com.dji.common.dto.sf;

import lombok.Data;

import javax.validation.Valid;
import javax.validation.constraints.DecimalMin;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
public class SfShipmentCreateDTO {
    @Valid
    @NotNull(message = "寄件信息不能为空")
    private SfAddressDTO sender;
    @Valid
    @NotNull(message = "收件信息不能为空")
    private SfAddressDTO receiver;
    /** 1寄方付，2收方付。 */
    private Integer payMethod = 1;
    /** 1顺丰特快，2顺丰标快。实际可用值以顺丰应用授权为准。 */
    private Integer expressTypeId = 2;
    @NotNull(message = "包裹重量不能为空")
    @DecimalMin(value = "0.001", message = "包裹重量必须大于0")
    private BigDecimal weightKg;
    @NotNull(message = "上门取件开始时间不能为空")
    private LocalDateTime pickupStartTime;
    @NotNull(message = "上门取件结束时间不能为空")
    private LocalDateTime pickupEndTime;
    @DecimalMin(value = "0.01", message = "保价金额必须大于0")
    private BigDecimal insuredValue;
    @Size(max = 100, message = "物品描述最多100个字")
    private String cargoDescription = "摄影器材";
    @Size(max = 100, message = "留言最多100个字")
    private String remark;
}
