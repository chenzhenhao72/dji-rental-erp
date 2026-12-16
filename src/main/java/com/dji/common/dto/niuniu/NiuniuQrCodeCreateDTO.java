package com.dji.common.dto.niuniu;

import lombok.Data;

import javax.validation.constraints.DecimalMax;
import javax.validation.constraints.DecimalMin;
import javax.validation.constraints.Max;
import javax.validation.constraints.Min;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Pattern;
import javax.validation.constraints.Size;
import java.math.BigDecimal;

@Data
public class NiuniuQrCodeCreateDTO {
    private Long niuniuAccountId;

    @NotNull(message = "请选择免押码类型")
    @Min(value = 2, message = "免押码类型不正确")
    @Max(value = 3, message = "免押码类型不正确")
    private Integer goodsType;

    @NotNull(message = "请选择二维码模式")
    @Min(value = 1, message = "二维码模式不正确")
    @Max(value = 2, message = "二维码模式不正确")
    private Integer qrMode;

    @Min(value = 1, message = "有效分钟数不能小于1")
    @Max(value = 1440, message = "有效分钟数不能超过1440")
    private Integer effectiveMinute = 5;

    @NotNull(message = "请填写免押金额")
    @DecimalMin(value = "1", message = "免押金额不能低于1元")
    @DecimalMax(value = "20000", message = "免押金额不能超过20000元")
    private BigDecimal amount;

    @NotNull(message = "请填写实际总租金")
    @DecimalMin(value = "20", message = "实际总租金不能低于20元")
    private BigDecimal totalRentPrice;

    @NotBlank(message = "请选择租赁开始日期")
    @Pattern(regexp = "\\d{4}-\\d{2}-\\d{2}", message = "租赁开始日期格式不正确")
    private String rentStartTime;

    @NotBlank(message = "请选择租赁结束日期")
    @Pattern(regexp = "\\d{4}-\\d{2}-\\d{2}", message = "租赁结束日期格式不正确")
    private String rentEndTime;

    @NotNull(message = "请填写免押时间")
    @Min(value = 1, message = "免押时间不能少于1天")
    @Max(value = 360, message = "免押时间不能超过360天")
    private Integer day;

    @NotBlank(message = "请填写免押物品名称")
    @Size(max = 200, message = "免押物品名称不能超过200字")
    private String orderTitle;

    /** 前端在一次生成流程内保持不变，用于避免网络重试重复创建外部免押码。 */
    @NotBlank(message = "缺少生成请求标识")
    @Pattern(regexp = "[A-Za-z0-9-]{16,64}", message = "生成请求标识格式不正确")
    private String requestKey;

    /** 从租赁订单行发起生成时传入；后端持久化完整业务意图，供同步后精确自动回填。 */
    private Long rentalOrderId;
}
