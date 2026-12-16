package com.dji.entity;
import lombok.*;
import com.baomidou.mybatisplus.annotation.*;
import java.math.BigDecimal;
import java.time.*;
@Data @EqualsAndHashCode(callSuper=true) @TableName(value="payroll_employee",autoResultMap=true) public class PayrollEmployee extends BasePojo    {
    private Long monthId;
    private String employeeKey;
    private Long userId;
    private Long sourceUserId;
    @com.fasterxml.jackson.annotation.JsonProperty("username")     private String username;
    @com.fasterxml.jackson.annotation.JsonProperty("userName")     private String userName;
    private BigDecimal amount;
    @TableField(exist=false) private BigDecimal baseAmount;
    @TableField(exist=false) private BigDecimal perOrderAmount;
    @TableField(exist=false) private Integer orderCount;
    @TableField(exist=false) private BigDecimal commissionAmount;
    private String remark;
    public String getUsername()   {
        return username;
    }
    public void setUsername(String username)   {
        this.username = username;
    }
    public String getUserName()   {
        return userName;
    }
    public void setUserName(String userName)   {
        this.userName = userName;
    }
}
