package com.dji.service;

import com.dji.common.vo.RentalOrderCompleteResultVO;
import com.dji.entity.RentalOrder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Coordinates a rental closeout with the associated Niuniu snapshot.
 *
 * <p>Do not make this method transactional: the Niuniu completion is a remote,
 * irreversible action.  It must succeed (or already be complete) before the
 * local order is completed.  If the local write fails afterwards, a retry only
 * completes the local order because Niuniu reports ALREADY_COMPLETED.</p>
 */
@Service
@RequiredArgsConstructor
public class RentalOrderCloseoutService {

    private final RentalOrderService rentalOrderService;
    private final NiuniuOrderService niuniuOrderService;

    /** Shared local-only gates run before the durable scan/legacy reservation is committed. */
    public void preflightComplete(Long rentalOrderId, Long holderUserId) {
        rentalOrderService.preflightComplete(rentalOrderId, holderUserId);
        preflightDeposit(rentalOrderId);
    }

    public void preflightDeposit(Long rentalOrderId) {
        niuniuOrderService.preflightLinkedRentalOrderCompletion(rentalOrderService.getById(rentalOrderId));
    }

    /** Scan coordinator reserves/validates first and commits local state + journal together afterwards. */
    public String closeLinkedDepositForScan(Long rentalOrderId, Long holderUserId) {
        preflightComplete(rentalOrderId, holderUserId);
        return niuniuOrderService.completeLinkedRentalOrder(rentalOrderService.getById(rentalOrderId));
    }

    public RentalOrderCompleteResultVO complete(Long rentalOrderId, Long holderUserId) {
        preflightComplete(rentalOrderId, holderUserId);
        // Applies the existing data-scope check before touching a remote order.
        RentalOrder order = rentalOrderService.getById(rentalOrderId);
        String niuniuStatus = niuniuOrderService.completeLinkedRentalOrder(order);

        // This remains the single place that calculates profit and transitions
        // equipment/order state.  It runs only after the remote closeout is safe.
        rentalOrderService.complete(rentalOrderId, holderUserId);
        return new RentalOrderCompleteResultVO(rentalOrderId, "COMPLETED", niuniuStatus);
    }
}
