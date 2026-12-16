package com.dji.common.vo;

import lombok.Data;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import java.util.List;

@Data
public class MenuVO {
    @ApiModelProperty(value = "菜单ID", required = false)
    private Long id;
    @ApiModelProperty(value = "菜单名称", required = false)
    private String name;
    @ApiModelProperty(value = "路由路径", required = false)
    private String path;
    @ApiModelProperty(value = "图标", required = false)
    private String icon;
    @ApiModelProperty(value = "子菜单", required = false)
    private List<MenuVO> children;
}