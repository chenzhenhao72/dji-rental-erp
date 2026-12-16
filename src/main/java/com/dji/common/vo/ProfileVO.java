package com.dji.common.vo;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
@ApiModel("当前用户个人资料")
public class ProfileVO {

    private Long id;
    private String username;
    private String name;
    private Integer sex;
    private String mobile;
    private String email;
    private String avatar;

    @ApiModelProperty("当前有效角色名称")
    private List<String> roleNames;

    private LocalDateTime createTime;
}
