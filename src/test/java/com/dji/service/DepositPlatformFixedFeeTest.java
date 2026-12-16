package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.common.dto.DepositPlatformDTO;
import com.dji.entity.DepositPlatform;
import com.dji.entity.DepositPlatformMerchant;
import com.dji.entity.RentalOrder;
import com.dji.repository.DepositPlatformRepository;
import com.dji.repository.RentalOrderRepository;
import com.dji.repository.EquipmentRepository;
import com.dji.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DepositPlatformFixedFeeTest {

    @Mock private DepositPlatformRepository platformRepository;
    @Mock private RentalOrderRepository orderRepository;
    @Mock private DepositPlatformMerchantService merchantService;

    @Test
    void createsPlatformWithFixedFeeAndRejectsNegativeFee() {
        DepositPlatformService service = new DepositPlatformService(platformRepository, orderRepository, merchantService);
        when(platformRepository.selectList(any(LambdaQueryWrapper.class))).thenReturn(Collections.emptyList());
        DepositPlatformDTO dto = new DepositPlatformDTO();
        dto.setName("闲鱼官方免押");
        dto.setCode("XYGFMY");
        dto.setFixedFee(new BigDecimal("1.500"));

        service.add(dto);

        ArgumentCaptor<DepositPlatform> saved = ArgumentCaptor.forClass(DepositPlatform.class);
        verify(platformRepository).insert(saved.capture());
        assertEquals(new BigDecimal("1.500"), saved.getValue().getFixedFee());

        DepositPlatformDTO invalid = new DepositPlatformDTO();
        invalid.setName("无效平台");
        invalid.setFixedFee(new BigDecimal("-0.01"));
        assertThrows(IllegalArgumentException.class, () -> service.add(invalid));
    }

    @Test
    void omittedFixedFeeOnUpdateLeavesExistingFeeUntouched() {
        DepositPlatformService service = new DepositPlatformService(platformRepository, orderRepository, merchantService);
        DepositPlatformDTO dto = new DepositPlatformDTO();
        dto.setId(10L);
        dto.setName("闲鱼官方免押");
        dto.setCode("XYGFMY");

        service.update(dto);

        ArgumentCaptor<DepositPlatform> saved = ArgumentCaptor.forClass(DepositPlatform.class);
        verify(platformRepository).updateById(saved.capture());
        assertNull(saved.getValue().getFixedFee());
    }

    @Test
    void changingMerchantWithinTheSamePlatformKeepsTheOrdersFixedFeeSnapshot() {
        DepositPlatformService platforms = mock(DepositPlatformService.class);
        RentalOrderService service = newOrderService(platforms);
        DepositPlatformMerchant merchant = new DepositPlatformMerchant();
        merchant.setId(11L);
        merchant.setDepositPlatformId(5L);
        merchant.setName("同平台新商户");
        merchant.setFeeRate(new BigDecimal("0.0200"));
        DepositPlatform platform = new DepositPlatform();
        platform.setId(5L);
        platform.setName("免押平台");
        platform.setFixedFee(new BigDecimal("2.000"));
        when(platforms.getMerchantById(11L)).thenReturn(merchant);
        when(platforms.getById(5L)).thenReturn(platform);

        RentalOrder existing = new RentalOrder();
        existing.setDepositPlatformId(5L);
        existing.setDepositPlatformMerchantId(10L);
        existing.setDepositFeeRate(new BigDecimal("0.0100"));
        existing.setDepositFixedFee(new BigDecimal("1.500"));
        RentalOrder update = new RentalOrder();
        update.setDepositPlatformMerchantId(11L);

        service.applyMerchantSelectionChanges(update, existing);

        assertEquals(new BigDecimal("0.0200"), update.getDepositFeeRate());
        assertEquals(new BigDecimal("1.500"), update.getDepositFixedFee());
    }

    @Test
    void changingToAnotherPlatformUsesItsCurrentFeeAndIgnoresClientSnapshot() {
        DepositPlatformService platforms = mock(DepositPlatformService.class);
        RentalOrderService service = newOrderService(platforms);
        DepositPlatformMerchant merchant = new DepositPlatformMerchant();
        merchant.setId(21L);
        merchant.setDepositPlatformId(6L);
        merchant.setName("新平台商户");
        merchant.setFeeRate(new BigDecimal("0.0100"));
        DepositPlatform platform = new DepositPlatform();
        platform.setId(6L);
        platform.setName("新平台");
        platform.setFixedFee(new BigDecimal("2.000"));
        when(platforms.resolveMerchant(6L, null)).thenReturn(merchant);
        when(platforms.getById(6L)).thenReturn(platform);

        RentalOrder existing = new RentalOrder();
        existing.setDepositPlatformId(5L);
        existing.setDepositPlatformMerchantId(10L);
        existing.setDepositFeeRate(new BigDecimal("0.0160"));
        existing.setDepositFixedFee(new BigDecimal("1.500"));
        RentalOrder update = new RentalOrder();
        update.setDepositPlatformId(6L);
        update.setDepositFixedFee(new BigDecimal("999.000"));

        service.applyMerchantSelectionChanges(update, existing);

        assertEquals(6L, update.getDepositPlatformId());
        assertEquals(21L, update.getDepositPlatformMerchantId());
        assertEquals(new BigDecimal("0.0100"), update.getDepositFeeRate());
        assertEquals(new BigDecimal("2.000"), update.getDepositFixedFee());
    }

    private static RentalOrderService newOrderService(DepositPlatformService platforms) {
        return new RentalOrderService(
                mock(RentalOrderRepository.class), mock(EquipmentRepository.class), mock(PlatformService.class), platforms,
                mock(UserRepository.class), mock(PromoterService.class), mock(CategoryService.class),
                mock(OrderProfitCalculator.class), mock(RentalRiskEnrichmentService.class), mock(NiuniuOrderLinkService.class),
                mock(EquipmentHolderResolver.class), mock(OrderAccessoryService.class),
                mock(com.dji.repository.XianguanjiaOrderRepository.class), mock(XianguanjiaOrderSyncService.class),
                mock(XianyuSellerOrderLinkService.class), mock(AuditLogService.class), mock(com.dji.service.sf.SfShipmentCancellationGuard.class));
    }
}
