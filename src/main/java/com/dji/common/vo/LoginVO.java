package com.dji.common.vo;

import lombok.Data;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import java.util.List;

@Data
public class LoginVO {
    @ApiModelProperty(value = "用户ID", required = false)
    private Long id;
    @ApiModelProperty(value = "用户名", required = false)
    private String username;
    @ApiModelProperty(value = "姓名", required = false)
    private String name;
    @ApiModelProperty(value = "头像", required = false)
    private String avatar;
    @ApiModelProperty(value = "访问令牌", required = false)
    private String accessToken;
    @ApiModelProperty(value = "过期时间", required = false)
    private Long expireTime;
    @ApiModelProperty(value = "菜单列表", required = false)
    private List<MenuVO> menus;
    @ApiModelProperty(value = "权限标识列表", required = false)
    private List<String> permissions;
    @ApiModelProperty(value = "角色名称列表")
    private List<String> roleNames;
}