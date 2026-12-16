package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sf_sender_address")
public class SfSenderAddress extends BasePojo {
    private Long userId;
    private String contactName;
    private String contactMobile;
    private String province;
    private String city;
    private String district;
    private String address;
}
