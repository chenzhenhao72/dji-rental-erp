package com.dji.task;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.dji.common.EquipmentStatusRules;
import com.dji.entity.Equipment;
import com.dji.entity.RentalOrder;
import com.dji.repository.EquipmentRepository;
import com.dji.repository.RentalOrderRepository;
import com.dji.service.EquipmentHolderResolver;
import com.dji.service.OperationMetricsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 每小时按排期回填设备持有人。
 *
 * <p>解决的问题：机器经常从上一位客户直接寄给下一位客户，运营事后补点「完成订单」时，
 * 那个动作会把持有人强行改成操作的员工，可机器根本没回过仓库。
 * 结果设备档案上挂着同事的名字，实际却在客户手上。</p>
 *
 * <p>这里不看按钮点没点，只按订单排期反推：今天落在哪张订单的
 * {@link EquipmentHolderResolver#isHolding 持有窗口}内，持有人就记那位客户。</p>
 *
 * <p><b>只往「客户持有」这个方向纠正。</b>今天不在任何窗口内时一律不动——
 * 那说明机器已经收回，持有人由运营在完成订单时填写，任务不该去覆盖手工维护的数据。</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class EquipmentHolderSyncTask {

    /** 与 @Scheduled 的 zone 保持一致：cron 按上海时间触发，"今天"也必须按上海时间算，
     *  否则服务器时区不是 Asia/Shanghai 时，跨零点这一跑会用错日期 */
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static final String HOLDER_CUSTOMER = "CUSTOMER";
    private static final String STATUS_MAINTENANCE = EquipmentStatusRules.MAINTENANCE;
    private static final String STATUS_DISABLED = EquipmentStatusRules.DISABLED;
    private static final String STATUS_SOLD = EquipmentStatusRules.SOLD;

    private final EquipmentRepository equipmentRepository;
    private final RentalOrderRepository orderRepository;
    private final EquipmentHolderResolver holderResolver;
    private final OperationMetricsService operationMetricsService;

    /** 每小时第 5 分钟跑，避开整点的设备状态同步，免得两个任务同时抢同一批行 */
    @Scheduled(cron = "0 5 * * * ?", zone = "Asia/Shanghai")
    public void syncEquipmentHolder() {
        long start = System.currentTimeMillis();
        boolean success = true;
        String errorMessage = null;
        try {
            LocalDate today = LocalDate.now(ZONE);
            log.info("【设备持有人同步】任务开始，今日={}", today);

            // 维修/禁用设备不允许由排期任务覆盖人工状态或持有人。
            List<Equipment> devices = equipmentRepository.selectList(new LambdaQueryWrapper<Equipment>()
                    .eq(Equipment::getDeleteStatus, false)
                    .ne(Equipment::getStatus, STATUS_MAINTENANCE)
                    .ne(Equipment::getStatus, STATUS_DISABLED)
                    .ne(Equipment::getStatus, STATUS_SOLD)).stream()
                    .filter(device -> !EquipmentStatusRules.isDisabled(device.getStatus()))
                    .collect(Collectors.toList());
            if (devices.isEmpty()) {
                log.info("【设备持有人同步】无设备需要处理");
                return;
            }

            Map<Long, List<RentalOrder>> ordersByEquipment = orderRepository.selectList(
                            new LambdaQueryWrapper<RentalOrder>()
                                    .eq(RentalOrder::getDeleteStatus, false)
                                    // 用 resolver 暴露的同一份状态集合，两边不会各改各的
                                    .in(RentalOrder::getStatus, EquipmentHolderResolver.HOLDING_STATUSES))
                    .stream()
                    .filter(o -> o != null && o.getEquipmentId() != null)
                    .collect(Collectors.groupingBy(RentalOrder::getEquipmentId));

            int updated = 0;
            int unchanged = 0;
            int skipped = 0;
            int failed = 0;

            for (Equipment device : devices) {
                try {
                    RentalOrder holding = holderResolver.resolveHolderOrder(
                            ordersByEquipment.getOrDefault(device.getId(), Collections.emptyList()), today);
                    if (holding == null) {
                        // 不在任何持有窗口内：机器应该已经收回，持有人交给运营维护
                        skipped++;
                        continue;
                    }
                    String customerName = holding.getCustomerName();
                    if (customerName == null || customerName.trim().isEmpty()) {
                        skipped++;
                        continue;
                    }
                    if (HOLDER_CUSTOMER.equals(device.getCurrentHolderType())
                            && customerName.equals(device.getCurrentHolderName())) {
                        unchanged++;
                        continue;
                    }
                    equipmentRepository.update(null, new UpdateWrapper<Equipment>()
                            .eq("id", device.getId())
                            .set("current_holder_type", HOLDER_CUSTOMER)
                            // 客户不是系统用户，这一列必须清掉，
                            // 否则会留着上一任员工的 ID，前端按 ID 反查会显示成员工
                            .set("current_holder_user_id", null)
                            .set("current_holder_name", customerName));
                    updated++;
                    log.info("【设备持有人同步】设备 {} 持有人 {} → {}（订单 {}）",
                            device.getSn(), device.getCurrentHolderName(), customerName, holding.getOrderNo());
                } catch (Exception e) {
                    failed++;
                    log.error("【设备持有人同步】设备 {} 处理失败: {}", device.getSn(), e.getMessage(), e);
                }
            }

            log.info("【设备持有人同步】任务完成，设备数={}，已更新={}，无变化={}，跳过={}，失败={}",
                    devices.size(), updated, unchanged, skipped, failed);
            if (failed > 0) {
                success = false;
                errorMessage = "任务中存在失败项，失败设备数=" + failed;
            }
        } catch (Exception e) {
            success = false;
            errorMessage = e.getMessage();
            log.error("【设备持有人同步】任务执行异常", e);
            throw e;
        } finally {
            operationMetricsService.recordTaskExecution(
                    "设备持有人每小时同步", success, System.currentTimeMillis() - start, errorMessage);
        }
    }
}
