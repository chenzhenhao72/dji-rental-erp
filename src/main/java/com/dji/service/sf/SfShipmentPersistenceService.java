package com.dji.service.sf;

import com.dji.common.dto.sf.SfAddressDTO;
import com.dji.common.dto.sf.SfShipmentCreateDTO;
import com.dji.common.vo.sf.SfShipmentOptionsVO;
import com.dji.common.vo.sf.SfShipmentVO;
import com.dji.entity.LogisticsCompany;
import com.dji.entity.RentalOrder;
import com.dji.entity.SfSenderAddress;
import com.dji.entity.SfShipment;
import com.dji.entity.User;
import com.dji.repository.LogisticsCompanyRepository;
import com.dji.repository.RentalOrderRepository;
import com.dji.repository.SfSenderAddressRepository;
import com.dji.repository.SfShipmentRepository;
import com.dji.repository.UserRepository;
import com.dji.security.DataScope;
import com.dji.security.SecurityUtils;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class SfShipmentPersistenceService {
    private final RentalOrderRepository orderRepository;
    private final SfShipmentRepository shipmentRepository;
    private final SfSenderAddressRepository senderAddressRepository;
    private final UserRepository userRepository;
    private final LogisticsCompanyRepository logisticsCompanyRepository;
    private final ObjectMapper objectMapper;
    private final SfShipmentApiCodec codec;
    @Autowired(required = false)
    private com.dji.repository.EquipmentDirectShipPlanRepository directShipPlanRepository;
    @Autowired(required = false)
    private com.dji.service.EquipmentDirectShipPlanService directShipPlanService;

    @Transactional
    public SfShipmentReservation reserve(Long orderId, SfShipmentCreateDTO request, boolean sandbox) {
        RentalOrder order = requireAccessibleOrderForUpdate(orderId);
        boolean protectedDirectShip = directShipPlanService != null
                ? directShipPlanService.findPlannedIncomingForUpdate(orderId) != null
                : directShipPlanRepository != null && directShipPlanRepository.findPlannedToForUpdate(orderId) != null;
        if (protectedDirectShip) {
            throw new IllegalArgumentException("该订单已安排上一租客直发，仓库不要重复创建顺丰寄件");
        }
        SfShipment active = shipmentRepository.findActiveByOrderIdForUpdate(orderId);
        SfShipment existing = SfShipmentPolicy.validateCreate(order, active);
        if (existing != null) return new SfShipmentReservation(existing, false);
        validateRequest(request);

        SfShipment shipment = new SfShipment();
        shipment.setRentalOrderId(orderId);
        shipment.setSfOrderId(nextSfOrderId(orderId));
        shipment.setEnvironment(sandbox ? "SANDBOX" : "PROD");
        shipment.setStatus("RESERVED");
        shipment.setSenderSnapshotJson(write(request.getSender()));
        shipment.setReceiverSnapshotJson(write(request.getReceiver()));
        shipment.setRequestPayloadJson(codec.createOrderPayload(shipment.getSfOrderId(), order.getOrderNo(), request));
        shipment.setRequestHash(sha256(shipment.getRequestPayloadJson()));
        shipment.setTrackingFillStatus("PENDING");
        shipment.setPayMethod(request.getPayMethod() == null ? 1 : request.getPayMethod());
        shipment.setExpressTypeId(request.getExpressTypeId() == null ? 2 : request.getExpressTypeId());
        shipment.setWeightKg(request.getWeightKg());
        shipment.setInsuredValue(request.getInsuredValue());
        shipment.setPickupStartTime(request.getPickupStartTime());
        shipment.setPickupEndTime(request.getPickupEndTime());
        shipment.setVerifyAttempts(0);
        shipment.setDeleteStatus(false);
        shipmentRepository.insert(shipment);
        return new SfShipmentReservation(shipment, true);
    }

    @Transactional
    public SfShipment markSubmitting(Long shipmentId) {
        SfShipment shipment = requireShipmentForUpdate(shipmentId);
        if ("RESERVED".equals(shipment.getStatus())) {
            shipment.setStatus("SUBMITTING");
            shipment.setSubmittedAt(LocalDateTime.now());
            shipmentRepository.updateById(shipment);
        }
        return shipment;
    }

    @Transactional
    public SfShipment finishCreate(Long shipmentId, SfApiResult result) {
        SfShipment shipment = requireShipmentForUpdate(shipmentId);
        shipment.setResponsePayloadJson(result.getRawResponse());
        shipment.setErrorCode(result.getErrorCode());
        shipment.setErrorMessage(limit(result.getErrorMessage(), 500));
        shipment.setFilterResult(result.getFilterResult());
        shipment.setResolvedAt(LocalDateTime.now());
        if (result.getOutcome() == SfApiResult.Outcome.SUCCESS) {
            shipment.setWaybillNo(result.getWaybillNo());
            shipment.setStatus("CREATED");
            fillTrackingNumber(shipment);
        } else if (result.getOutcome() == SfApiResult.Outcome.PENDING_REVIEW) {
            shipment.setWaybillNo(result.getWaybillNo());
            shipment.setStatus("PENDING_REVIEW");
            shipment.setTrackingFillStatus("PENDING");
        } else if (result.getOutcome() == SfApiResult.Outcome.UNKNOWN) {
            shipment.setStatus("VERIFYING");
        } else {
            shipment.setStatus("CREATE_FAILED");
        }
        shipmentRepository.updateById(shipment);
        return shipment;
    }

    @Transactional
    public void markCreateUnknown(Long shipmentId, String message) {
        SfShipment shipment = requireShipmentForUpdate(shipmentId);
        shipment.setStatus("VERIFYING");
        shipment.setErrorCode("TRANSPORT_UNKNOWN");
        shipment.setErrorMessage(limit(message, 500));
        shipmentRepository.updateById(shipment);
    }

    @Transactional
    public SfShipmentCancelReservation startCancel(Long orderId, Long shipmentId) {
        RentalOrder order = requireAccessibleOrderForUpdate(orderId);
        SfShipment shipment = requireShipmentForUpdate(shipmentId);
        if (!orderId.equals(shipment.getRentalOrderId())) throw new IllegalArgumentException("顺丰寄件不属于该租赁订单");
        if ("CANCEL_PENDING".equals(shipment.getStatus()) || "CANCEL_UNKNOWN".equals(shipment.getStatus())) {
            return new SfShipmentCancelReservation(shipment, false);
        }
        SfShipmentPolicy.validateCancel(order, shipment);
        shipment.setStatus("CANCEL_PENDING");
        shipment.setErrorCode(null);
        shipment.setErrorMessage(null);
        shipmentRepository.updateById(shipment);
        return new SfShipmentCancelReservation(shipment, true);
    }

    @Transactional
    public SfShipment finishCancel(Long shipmentId, SfApiResult result) {
        SfShipment shipment = requireShipmentForUpdate(shipmentId);
        shipment.setResponsePayloadJson(result.getRawResponse());
        shipment.setErrorCode(result.getErrorCode());
        shipment.setErrorMessage(limit(result.getErrorMessage(), 500));
        if (result.isSuccess()) {
            RentalOrder order = orderRepository.findByIdForUpdate(shipment.getRentalOrderId());
            if (order != null && same(order.getTrackingNoSend(), shipment.getWaybillNo())) {
                order.setTrackingNoSend(null);
                orderRepository.updateById(order);
                shipment.setTrackingFillStatus("CLEARED");
            }
            shipment.setStatus("CANCELLED");
            shipment.setCancelledAt(LocalDateTime.now());
            shipment.setResolvedAt(LocalDateTime.now());
        } else if (result.getOutcome() == SfApiResult.Outcome.UNKNOWN) {
            shipment.setStatus("CANCEL_UNKNOWN");
        } else {
            shipment.setStatus("CANCEL_FAILED");
        }
        shipmentRepository.updateById(shipment);
        return shipment;
    }

    @Transactional
    public void markCancelUnknown(Long shipmentId, String message) {
        SfShipment shipment = requireShipmentForUpdate(shipmentId);
        shipment.setStatus("CANCEL_UNKNOWN");
        shipment.setErrorCode("TRANSPORT_UNKNOWN");
        shipment.setErrorMessage(limit(message, 500));
        shipmentRepository.updateById(shipment);
    }

    public List<SfShipment> listAccessible(Long orderId) {
        requireAccessibleOrder(orderId);
        return shipmentRepository.findByOrderId(orderId);
    }

    public SfShipment findActiveAccessible(Long orderId) {
        requireAccessibleOrder(orderId);
        return shipmentRepository.findActiveByOrderId(orderId);
    }

    public SfShipmentOptionsVO getOptions(Long orderId, boolean enabled, boolean sandbox) {
        RentalOrder order = requireAccessibleOrder(orderId);
        User owner = order.getCreateUser() == null ? null : userRepository.findById(order.getCreateUser());
        SfSenderAddress saved = order.getCreateUser() == null ? null
                : senderAddressRepository.findByUserId(order.getCreateUser());
        SfShipmentOptionsVO result = new SfShipmentOptionsVO();
        result.setEnabled(enabled);
        result.setSandbox(sandbox);
        result.setOrderId(order.getId());
        result.setOrderNo(order.getOrderNo());
        result.setOrderStatus(order.getStatus());
        result.setSenderOwnerUserId(order.getCreateUser());
        result.setSenderOwnerUsername(owner == null ? null : owner.getUsername());
        result.setSender(toAddress(saved, owner));
        SfAddressDTO receiver = SfAddressParser.parse(order.getCustomerAddress());
        receiver.setContact(order.getCustomerName());
        receiver.setMobile(order.getCustomerMobile());
        result.setReceiver(receiver);
        result.setCurrentShipment(SfShipmentVO.from(shipmentRepository.findActiveByOrderId(orderId)));
        return result;
    }

    @Transactional
    public SfSenderAddress saveSenderDefault(Long orderId, SfAddressDTO address) {
        RentalOrder order = requireAccessibleOrderForUpdate(orderId);
        if (order.getCreateUser() == null) throw new IllegalArgumentException("订单尚无所属用户，不能保存默认寄件地址");
        Long actor = SecurityUtils.getCurrentUserId();
        if (actor != null && !actor.equals(order.getCreateUser())
                && !SecurityUtils.hasPermission("user:update") && !SecurityUtils.isAdmin()) {
            throw new IllegalArgumentException("只能保存本人默认寄件地址");
        }
        if (address == null || !address.isComplete()) throw new IllegalArgumentException("寄件地址不完整");
        validatePhone(address.getMobile(), "寄件人");
        SfSenderAddress entity = senderAddressRepository.findByUserIdForUpdate(order.getCreateUser());
        if (entity == null) {
            entity = new SfSenderAddress();
            entity.setUserId(order.getCreateUser());
            entity.setDeleteStatus(false);
            copy(address, entity);
            senderAddressRepository.insert(entity);
        } else {
            copy(address, entity);
            senderAddressRepository.updateById(entity);
        }
        return entity;
    }

    public List<SfShipment> reconcileCandidates(int limit) {
        return shipmentRepository.findReconcileCandidates(limit);
    }

    @Transactional
    public SfShipment incrementVerifyAttempt(Long shipmentId) {
        SfShipment shipment = requireShipmentForUpdate(shipmentId);
        shipment.setVerifyAttempts((shipment.getVerifyAttempts() == null ? 0 : shipment.getVerifyAttempts()) + 1);
        shipmentRepository.updateById(shipment);
        return shipment;
    }

    @Transactional
    public void keepVerifying(Long shipmentId, SfApiResult result) {
        SfShipment shipment = requireShipmentForUpdate(shipmentId);
        shipment.setStatus("VERIFYING");
        shipment.setErrorCode(result.getErrorCode());
        shipment.setErrorMessage(limit(result.getErrorMessage(), 500));
        shipment.setResponsePayloadJson(result.getRawResponse());
        shipmentRepository.updateById(shipment);
    }

    @Transactional
    public void markManualReview(Long shipmentId, SfApiResult result) {
        SfShipment shipment = requireShipmentForUpdate(shipmentId);
        shipment.setStatus("MANUAL_REVIEW");
        shipment.setErrorCode(result.getErrorCode());
        shipment.setErrorMessage(limit(result.getErrorMessage(), 500));
        shipment.setResponsePayloadJson(result.getRawResponse());
        shipmentRepository.updateById(shipment);
    }

    @Transactional
    public SfShipment retryTrackingFill(Long shipmentId) {
        SfShipment shipment = requireShipmentForUpdate(shipmentId);
        if ("CREATED".equals(shipment.getStatus()) && hasText(shipment.getWaybillNo())) {
            fillTrackingNumber(shipment);
            shipmentRepository.updateById(shipment);
        }
        return shipment;
    }

    public RentalOrder requireAccessibleOrder(Long orderId) {
        RentalOrder order = orderRepository.findById(orderId);
        checkAccessible(order);
        return order;
    }

    private RentalOrder requireAccessibleOrderForUpdate(Long orderId) {
        RentalOrder order = orderRepository.findByIdForUpdate(orderId);
        checkAccessible(order);
        return order;
    }

    private void checkAccessible(RentalOrder order) {
        if (order == null) throw new IllegalArgumentException("租赁订单不存在");
        if (SecurityUtils.getCurrentUser() != null && !DataScope.canViewOrder(order)) {
            throw new IllegalArgumentException("租赁订单不存在或无权访问");
        }
    }

    private SfShipment requireShipmentForUpdate(Long shipmentId) {
        SfShipment shipment = shipmentRepository.findByIdForUpdate(shipmentId);
        if (shipment == null) throw new IllegalArgumentException("顺丰寄件记录不存在");
        return shipment;
    }

    private void fillTrackingNumber(SfShipment shipment) {
        RentalOrder order = orderRepository.findByIdForUpdate(shipment.getRentalOrderId());
        if (order == null || !"CONFIRMED".equals(order.getStatus())) {
            shipment.setTrackingFillStatus("CONFLICT");
            shipment.setErrorMessage("租赁订单状态已变化，运单号待人工回填");
            return;
        }
        if (hasText(order.getTrackingNoSend()) && !same(order.getTrackingNoSend(), shipment.getWaybillNo())) {
            shipment.setTrackingFillStatus("CONFLICT");
            shipment.setErrorMessage("租赁订单已有其他寄件单号，未覆盖");
            return;
        }
        order.setTrackingNoSend(shipment.getWaybillNo());
        LogisticsCompany sf = logisticsCompanyRepository.findByCode("SF");
        if (sf != null) {
            order.setLogisticsCompanyId(sf.getId());
            order.setLogisticsCompanyName(sf.getName());
        } else {
            order.setLogisticsCompanyName("顺丰速运");
        }
        orderRepository.updateById(order);
        shipment.setTrackingFillStatus("FILLED");
    }

    private static void validateRequest(SfShipmentCreateDTO request) {
        if (request == null || request.getSender() == null || !request.getSender().isComplete()) {
            throw new IllegalArgumentException("寄件地址不完整");
        }
        if (request.getReceiver() == null || !request.getReceiver().isComplete()) {
            throw new IllegalArgumentException("收件地址不完整");
        }
        validatePhone(request.getSender().getMobile(), "寄件人");
        validatePhone(request.getReceiver().getMobile(), "收件人");
        if (request.getWeightKg() == null || request.getWeightKg().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("包裹重量必须大于0");
        }
        if (request.getPayMethod() != null && request.getPayMethod() != 1 && request.getPayMethod() != 2) {
            throw new IllegalArgumentException("付款方式只支持寄方付或收方付");
        }
        if (request.getExpressTypeId() != null
                && request.getExpressTypeId() != 1 && request.getExpressTypeId() != 2) {
            throw new IllegalArgumentException("首期只支持顺丰标快或顺丰特快");
        }
        if (request.getPickupStartTime() == null || request.getPickupEndTime() == null
                || !request.getPickupEndTime().isAfter(request.getPickupStartTime())) {
            throw new IllegalArgumentException("上门取件时间范围不正确");
        }
        if (request.getPickupEndTime().isBefore(LocalDateTime.now())) {
            throw new IllegalArgumentException("上门取件结束时间已过");
        }
    }

    private static void validatePhone(String value, String label) {
        String normalized = value == null ? "" : value.replaceAll("[\\s-]", "");
        if (!normalized.matches("\\d{7,20}")) throw new IllegalArgumentException(label + "联系电话格式不正确");
    }

    private static SfAddressDTO toAddress(SfSenderAddress saved, User owner) {
        SfAddressDTO value = new SfAddressDTO();
        if (saved != null) {
            value.setContact(saved.getContactName());
            value.setMobile(saved.getContactMobile());
            value.setProvince(saved.getProvince());
            value.setCity(saved.getCity());
            value.setDistrict(saved.getDistrict());
            value.setAddress(saved.getAddress());
        } else if (owner != null) {
            value.setContact(hasText(owner.getName()) ? owner.getName() : owner.getUsername());
            value.setMobile(owner.getMobile());
        }
        return value;
    }

    private static void copy(SfAddressDTO source, SfSenderAddress target) {
        target.setContactName(source.getContact().trim());
        target.setContactMobile(source.getMobile().trim());
        target.setProvince(source.getProvince().trim());
        target.setCity(source.getCity().trim());
        target.setDistrict(source.getDistrict().trim());
        target.setAddress(source.getAddress().trim());
    }

    private static String nextSfOrderId(Long orderId) {
        return "DJI-SF-" + orderId + "-" + DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS")
                .format(LocalDateTime.now()) + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
    }

    private String write(Object value) {
        try { return objectMapper.writeValueAsString(value); }
        catch (JsonProcessingException e) { throw new IllegalStateException("顺丰寄件快照生成失败", e); }
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(64);
            for (byte b : digest) result.append(String.format("%02x", b));
            return result.toString();
        } catch (Exception e) { throw new IllegalStateException("顺丰请求摘要生成失败", e); }
    }

    private static boolean same(String left, String right) {
        return left != null && right != null && left.trim().equals(right.trim());
    }
    private static boolean hasText(String value) { return value != null && !value.trim().isEmpty(); }
    private static String limit(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
