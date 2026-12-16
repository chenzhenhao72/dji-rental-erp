package com.dji.common.dto.sf;

import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;

@Data
public class SfAddressDTO {
    @NotBlank(message = "联系人不能为空")
    @Size(max = 50, message = "联系人最多50个字")
    private String contact;
    @NotBlank(message = "联系电话不能为空")
    @Size(max = 30, message = "联系电话最多30个字")
    private String mobile;
    @NotBlank(message = "省份不能为空")
    @Size(max = 50, message = "省份最多50个字")
    private String province;
    @NotBlank(message = "城市不能为空")
    @Size(max = 50, message = "城市最多50个字")
    private String city;
    @NotBlank(message = "区县不能为空")
    @Size(max = 50, message = "区县最多50个字")
    private String district;
    @NotBlank(message = "详细地址不能为空")
    @Size(max = 255, message = "详细地址最多255个字")
    private String address;

    public boolean isComplete() {
        return hasText(contact) && hasText(mobile) && hasText(province)
                && hasText(city) && hasText(district) && hasText(address);
    }

    public boolean hasCompleteLocation() {
        return hasText(province) && hasText(city) && hasText(district) && hasText(address);
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }
}
