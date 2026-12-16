package com.dji.common.vo;

import com.dji.entity.NiuniuOrderSnapshot;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Data
public class NiuniuDashboardOverviewVO {
    private Long niuniuAccountId;
    private long totalOrders;
    private long runningOrders;
    private long linkedOrders;
    private long unlinkedOrders;
    private LocalDateTime lastSyncTime;
    private List<NiuniuOrderSnapshot> recentOrders = new ArrayList<>();
}
