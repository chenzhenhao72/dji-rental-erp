package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.dji.entity.NiuniuOrderSnapshot;
import com.dji.entity.RentalOrder;
import com.dji.repository.NiuniuOrderSnapshotRepository;
import com.dji.repository.RentalOrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 牛牛快照与租赁订单双向关联的唯一写入口。
 * 所有路径先锁租赁订单，再按快照 ID 升序锁定涉及的快照，避免交叉切换形成循环等待。
 */
@Service
@RequiredArgsConstructor
public class NiuniuOrderLinkService {

    private final NiuniuOrderSnapshotRepository snapshotRepository;
    private final RentalOrderRepository rentalOrderRepository;

    /** Snapshot id is the only unambiguous identity accepted by new write paths. */
    @Transactional
    public void reconcileRentalOrderLinkBySnapshotId(Long rentalOrderId, Long snapshotId) {
        if (snapshotId == null) {
            reconcileRentalOrderLink(rentalOrderId, null, null);
            return;
        }
        // Keep the global lock order: rental row first, then snapshot IDs ascending.
        RentalOrder order = rentalOrderRepository.findByIdForUpdate(rentalOrderId);
        if (order == null) throw new IllegalArgumentException("租赁订单不存在");
        NiuniuOrderSnapshot snapshot = snapshotRepository.findByIdForUpdate(snapshotId);
        if (snapshot == null || Boolean.TRUE.equals(snapshot.getDeleteStatus())) {
            throw new IllegalArgumentException("牛牛订单不存在");
        }
        if (order.getDepositPlatformMerchantId() != null
                && !java.util.Objects.equals(order.getDepositPlatformMerchantId(), snapshot.getDepositPlatformMerchantId())) {
            throw new IllegalArgumentException("租赁订单免押商户与牛牛账号商户不一致");
        }
        reconcileRentalOrderLink(rentalOrderId, snapshot.getNiuniuAccountId(), snapshot.getExternalOrderNo());
    }

    @Transactional
    public void reconcileRentalOrderLink(Long rentalOrderId, String externalOrderNo) {
        reconcileRentalOrderLink(rentalOrderId, null, externalOrderNo);
    }

    @Transactional
    public void reconcileRentalOrderLink(Long rentalOrderId, Long accountId, String externalOrderNo) {
        RentalOrder targetOrder = rentalOrderRepository.findByIdForUpdate(rentalOrderId);
        if (targetOrder == null) throw new IllegalArgumentException("租赁订单不存在");

        String desiredNo = StringUtils.hasText(externalOrderNo) ? externalOrderNo.trim() : null;
        NiuniuOrderSnapshot currentPreview = snapshotRepository.findByRentalOrderId(rentalOrderId);
        if (desiredNo != null && accountId == null)
            throw new IllegalArgumentException("牛牛关联必须使用快照ID或账号ID加免押号");
        NiuniuOrderSnapshot desiredPreview = desiredNo == null ? null
                : snapshotRepository.findByAccountIdAndExternalOrderNo(accountId, desiredNo);
        if (desiredNo != null && desiredPreview == null) {
            throw new IllegalArgumentException("该牛牛订单尚未同步到本地，请刷新牛牛订单后重试");
        }
        ensureLinkableStatus(desiredPreview, targetOrder, rentalOrderId, desiredNo);
        // 已占用的交叉切换在获取快照锁前直接失败，避免 R1/S1 与 R2/S2 互换形成死锁。
        if (desiredPreview != null && desiredPreview.getRentalOrderId() != null
                && !rentalOrderId.equals(desiredPreview.getRentalOrderId())) {
            throw new IllegalArgumentException("该牛牛订单已关联其他租赁订单");
        }

        Map<Long, NiuniuOrderSnapshot> locked = lockSnapshotsInIdOrder(currentPreview, desiredPreview);
        NiuniuOrderSnapshot current = lockedSnapshot(locked, currentPreview);
        NiuniuOrderSnapshot desired = lockedSnapshot(locked, desiredPreview);
        ensureLinkableStatus(desired, targetOrder, rentalOrderId, desiredNo);
        if (current != null && !rentalOrderId.equals(current.getRentalOrderId())) {
            throw new IllegalStateException("牛牛订单关联已变化，请重新操作");
        }
        if (desired != null && desired.getRentalOrderId() != null
                && !rentalOrderId.equals(desired.getRentalOrderId())) {
            throw new IllegalArgumentException("该牛牛订单已关联其他租赁订单");
        }

        if (desired == null) {
            if (current != null) updateSnapshotRentalOrderId(current, null);
            updateRentalOrderNiuniuNo(targetOrder, null, null, null, null);
            return;
        }
        if (current != null && !current.getId().equals(desired.getId())) {
            updateSnapshotRentalOrderId(current, null);
        }
        if (!rentalOrderId.equals(desired.getRentalOrderId())) {
            updateSnapshotRentalOrderId(desired, rentalOrderId);
        }
        if (!desiredNo.equals(targetOrder.getNiuniuDepositNo())
                || !java.util.Objects.equals(desired.getNiuniuAccountId(), targetOrder.getNiuniuAccountId())
                || !java.util.Objects.equals(desired.getNiuniuAccountName(), targetOrder.getNiuniuAccountName())) {
            updateRentalOrderNiuniuNo(targetOrder, desiredNo, desired.getNiuniuAccountId(), desired.getNiuniuAccountName(), desired.getId());
        }
    }

    /** 未生效订单只允许保留既有的完整关联，不允许新建、切换或修补单边关联。 */
    private void ensureLinkableStatus(NiuniuOrderSnapshot desired, RentalOrder targetOrder,
                                      Long rentalOrderId, String desiredNo) {
        if (desired == null || desired.getExternalStatus() == null
                || desired.getExternalStatus() != 0) {
            return;
        }
        boolean alreadyLinked = rentalOrderId.equals(desired.getRentalOrderId())
                && desiredNo != null && desiredNo.equals(targetOrder.getNiuniuDepositNo());
        if (!alreadyLinked) {
            throw new IllegalArgumentException("未生效牛牛订单不能关联租赁订单");
        }
    }

    /** 删除租赁订单前断开牛牛快照与订单两侧引用。 */
    @Transactional
    public int unlinkByRentalOrderId(Long rentalOrderId) {
        if (rentalOrderId == null) return 0;
        RentalOrder targetOrder = rentalOrderRepository.findByIdForUpdate(rentalOrderId);
        if (targetOrder == null) return 0;
        NiuniuOrderSnapshot snapshot = snapshotRepository.findByRentalOrderIdForUpdate(rentalOrderId);
        if (snapshot == null) {
            // 兼容历史单边引用：租赁单仍可能有免押号，但没有对应快照。
            if (targetOrder.getNiuniuDepositNo() != null || targetOrder.getNiuniuSnapshotId() != null) {
                updateRentalOrderNiuniuNo(targetOrder, null, null, null, null);
            }
            return 0;
        }
        updateSnapshotRentalOrderId(snapshot, null);
        updateRentalOrderNiuniuNo(targetOrder, null, null, null, null);
        return 1;
    }

    /** 解除操作必须仍指向用户确认的快照，过期请求不得解除后来建立的新关联。 */
    @Transactional
    public void unlinkSnapshot(Long snapshotId) {
        NiuniuOrderSnapshot preview = snapshotRepository.selectById(snapshotId);
        if (preview == null) throw new IllegalArgumentException("牛牛订单不存在");
        if (preview.getRentalOrderId() == null) return;

        Long rentalOrderId = preview.getRentalOrderId();
        RentalOrder targetOrder = rentalOrderRepository.findByIdForUpdate(rentalOrderId);
        if (targetOrder == null) throw new IllegalArgumentException("租赁订单不存在");
        NiuniuOrderSnapshot expected = snapshotRepository.findByIdForUpdate(snapshotId);
        NiuniuOrderSnapshot current = snapshotRepository.findByRentalOrderIdForUpdate(rentalOrderId);
        if (expected == null || current == null || !snapshotId.equals(current.getId())
                || !rentalOrderId.equals(expected.getRentalOrderId())) {
            throw new IllegalStateException("牛牛订单关联已变化，请刷新后重试");
        }
        updateSnapshotRentalOrderId(expected, null);
        updateRentalOrderNiuniuNo(targetOrder, null, null, null, null);
    }

    private Map<Long, NiuniuOrderSnapshot> lockSnapshotsInIdOrder(NiuniuOrderSnapshot first,
                                                                   NiuniuOrderSnapshot second) {
        List<Long> ids = new ArrayList<>();
        if (first != null && first.getId() != null) ids.add(first.getId());
        if (second != null && second.getId() != null && !ids.contains(second.getId())) ids.add(second.getId());
        Collections.sort(ids);
        Map<Long, NiuniuOrderSnapshot> locked = new LinkedHashMap<>();
        for (Long id : ids) {
            NiuniuOrderSnapshot snapshot = snapshotRepository.findByIdForUpdate(id);
            if (snapshot == null) throw new IllegalStateException("牛牛订单关联已变化，请重新操作");
            locked.put(id, snapshot);
        }
        return locked;
    }

    private NiuniuOrderSnapshot lockedSnapshot(Map<Long, NiuniuOrderSnapshot> locked,
                                                 NiuniuOrderSnapshot preview) {
        return preview == null ? null : locked.get(preview.getId());
    }

    private void updateSnapshotRentalOrderId(NiuniuOrderSnapshot snapshot, Long rentalOrderId) {
        UpdateWrapper<NiuniuOrderSnapshot> update = new UpdateWrapper<>();
        update.eq("id", snapshot.getId())
                .set("rental_order_id", rentalOrderId)
                .setSql("version = version + 1");
        if (snapshot.getVersion() != null) update.eq("version", snapshot.getVersion());
        if (snapshotRepository.update(null, update) != 1) {
            throw new IllegalStateException("牛牛订单关联发生并发冲突，请重新选择");
        }
        snapshot.setRentalOrderId(rentalOrderId);
        if (snapshot.getVersion() != null) snapshot.setVersion(snapshot.getVersion() + 1);
    }

    private void updateRentalOrderNiuniuNo(RentalOrder order, String externalOrderNo, Long accountId, String accountName, Long snapshotId) {
        LegacyHistoryMutationGuard.assertOrderMutable(order);
        int updated = rentalOrderRepository.update(null,
                new UpdateWrapper<RentalOrder>().eq("id", order.getId())
                        .set("niuniu_deposit_no", externalOrderNo)
                        .set("niuniu_account_id", accountId).set("niuniu_account_name", accountName).set("niuniu_snapshot_id", snapshotId));
        if (updated != 1) throw new IllegalStateException("租赁订单关联更新失败，请重新操作");
        order.setNiuniuDepositNo(externalOrderNo); order.setNiuniuAccountId(accountId); order.setNiuniuAccountName(accountName); order.setNiuniuSnapshotId(snapshotId);
    }
}
