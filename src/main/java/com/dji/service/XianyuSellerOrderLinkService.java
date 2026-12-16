package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.dji.entity.RentalOrder;
import com.dji.entity.XianyuSellerOrder;
import com.dji.repository.RentalOrderRepository;
import com.dji.repository.XianyuSellerOrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 卖家订单快照与既有租赁订单的本地关联协调器。
 *
 * <p>只在订单号完整字符串精确相等时补齐尚未关联的快照，不创建租赁订单，
 * 不覆盖已有关系，也不修改金额、归属、利润、分账或订单状态。</p>
 */
@Service
@RequiredArgsConstructor
public class XianyuSellerOrderLinkService {

    private final XianyuSellerOrderRepository sellerOrderRepository;
    private final RentalOrderRepository rentalOrderRepository;

    /** 删除租赁订单时断开所有仍指向该订单的卖家快照。 */
    @Transactional
    public int unlinkByRentalOrderId(Long rentalOrderId) {
        if (rentalOrderId == null) {
            return 0;
        }
        return sellerOrderRepository.update(null, new LambdaUpdateWrapper<XianyuSellerOrder>()
                .eq(XianyuSellerOrder::getRentalOrderId, rentalOrderId)
                .set(XianyuSellerOrder::getRentalOrderId, null));
    }

    @Transactional
    public int reconcileByOrderNo(String orderNo) {
        if (!StringUtils.hasText(orderNo)) {
            return 0;
        }
        RentalOrder rental = rentalOrderRepository.findByOrderNo(orderNo);
        if (rental == null || rental.getId() == null) {
            return 0;
        }
        return sellerOrderRepository.update(null, new LambdaUpdateWrapper<XianyuSellerOrder>()
                .eq(XianyuSellerOrder::getOrderId, orderNo)
                .isNull(XianyuSellerOrder::getRentalOrderId)
                .and(w -> w.isNull(XianyuSellerOrder::getBusinessType).or().ne(XianyuSellerOrder::getBusinessType, "BENEFIT"))
                .set(XianyuSellerOrder::getRentalOrderId, rental.getId()));
    }

    @Transactional
    public int reconcileUnlinkedByAccountId(Long accountId) {
        if (accountId == null) {
            return 0;
        }
        List<XianyuSellerOrder> snapshots = sellerOrderRepository.selectList(
                new LambdaQueryWrapper<XianyuSellerOrder>()
                        .eq(XianyuSellerOrder::getAccountId, accountId)
                        .isNull(XianyuSellerOrder::getRentalOrderId)
                        .orderByAsc(XianyuSellerOrder::getId));
        return reconcileSnapshots(snapshots);
    }

    /** 运维迁移后的运行期复核入口，仅处理当前仍未关联的快照。 */
    @Transactional
    public int reconcileAllUnlinked() {
        List<XianyuSellerOrder> snapshots = sellerOrderRepository.selectList(
                new LambdaQueryWrapper<XianyuSellerOrder>()
                        .isNull(XianyuSellerOrder::getRentalOrderId)
                        .orderByAsc(XianyuSellerOrder::getId));
        return reconcileSnapshots(snapshots);
    }

    private int reconcileSnapshots(List<XianyuSellerOrder> snapshots) {
        int linked = 0;
        if (snapshots == null) {
            return linked;
        }
        for (XianyuSellerOrder snapshot : snapshots) {
            linked += reconcileByOrderNo(snapshot.getOrderId());
        }
        return linked;
    }
}
