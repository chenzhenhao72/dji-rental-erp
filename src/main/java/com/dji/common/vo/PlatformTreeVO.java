package com.dji.common.vo;

import com.dji.entity.PlatformMerchant;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class PlatformTreeVO {
    private Long id;
    private String name;
    private String code;
    private List<PlatformMerchant> merchants = new ArrayList<>();
}
