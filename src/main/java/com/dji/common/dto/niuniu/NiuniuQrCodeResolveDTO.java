package com.dji.common.dto.niuniu;

import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Pattern;

@Data
public class NiuniuQrCodeResolveDTO {

    /** 多账号下与 requestKey 一起定位；旧客户端未传时仅允许该键唯一。 */
    private Long niuniuAccountId;

    @NotBlank(message = "请选择处理结果")
    @Pattern(regexp = "SUCCEEDED|VOID", message = "处理结果不正确")
    private String status;

    /** 人工在牛牛后台核对成功后回填的二维码内容。 */
    private String resultBase64;
}
