package com.dji.common.dto;

import lombok.Data;

import java.util.List;

/**
 * 父平台完整排序。客户端必须提交当前全部有效平台 ID，服务端以此原子重排。
 */
@Data
public class PlatformOrderDTO {
    private List<Long> ids;
}
