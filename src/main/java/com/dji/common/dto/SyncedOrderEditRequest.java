package com.dji.common.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import lombok.Data;
import javax.validation.constraints.*;
import java.util.Map;

@Data
public class SyncedOrderEditRequest {
    @NotBlank private String recordVersion;
    @NotNull @Size(min=1,max=60) private Map<String,Object> fields;
    @JsonAnySetter public void rejectUnknown(String name,Object value){throw new IllegalArgumentException("不支持的编辑字段："+name);}
}
