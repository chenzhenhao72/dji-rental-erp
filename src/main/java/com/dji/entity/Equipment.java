package com.dji.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("eq_equipment")
public class Equipment extends BasePojo {

    private String sn;
    private Long categoryId;
    @TableField(exist = false)
    private String categoryName;
    private String name;
    /** 当前持有人类型：EMPLOYEE-员工，CUSTOMER-租客 */
    private String currentHolderType;
    /** 当前持有人用户ID（员工时有值，租客时为空） */
    private Long currentHolderUserId;
    /** 当前持有人展示名称 */
    private String currentHolderName;
    private String status;
    /** Read-only current rental occupancy; never stored or accepted as an edit. */
    @TableField(exist = false)
    private String rentalStatus;
    private LocalDate activateDate;
    private LocalDate warrantyStart;
    private LocalDate warrantyEnd;
    private LocalDate purchaseDate;
    private BigDecimal price;
    /** 购买方用户 ID：档案归属关系，用于回显与服务端权威校验。 */
    private Long purchaserUserId;
    /** 设备购买方/采购归属，仅用于档案展示，不参与任何租金、利润或成本计算。 */
    private String purchaser;
    private String description;
    /** 设备二维码标识：随机串，贴在机身的标签只承载它，避免暴露自增ID或被枚举 */
    private String qrToken;

    public String getCurrentHolderType() {
        return currentHolderType;
    }

    public void setCurrentHolderType(String currentHolderType) {
        this.currentHolderType = currentHolderType;
    }

    public Long getCurrentHolderUserId() {
        return currentHolderUserId;
    }

    public void setCurrentHolderUserId(Long currentHolderUserId) {
        this.currentHolderUserId = currentHolderUserId;
    }

    public String getCurrentHolderName() {
        return currentHolderName;
    }

    public void setCurrentHolderName(String currentHolderName) {
        this.currentHolderName = currentHolderName;
    }
}
