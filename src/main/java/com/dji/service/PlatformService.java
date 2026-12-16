package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.dji.common.dto.PlatformDTO;
import com.dji.common.vo.PlatformTreeVO;
import com.dji.entity.Platform;
import com.dji.entity.PlatformMerchant;
import com.dji.entity.RentalOrder;
import com.dji.repository.PlatformRepository;
import com.dji.repository.RentalOrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import net.sourceforge.pinyin4j.PinyinHelper;
import javax.annotation.PostConstruct;
import java.math.BigDecimal;
import java.util.List;

/**
 * 运营平台服务。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PlatformService {

    private final PlatformRepository platformRepository;
    private final RentalOrderRepository rentalOrderRepository;
    private final PlatformMerchantService merchantService;

    /** 启动时初始化（表由 PlatformTableInitializer 创建，Service 负责初始化数据） */
    @PostConstruct
    public void initDefaultPlatforms() {
        try {
            // 闲鱼（默认）
            if (platformRepository.findByCode(Platform.CODE_XIANYU) == null) {
                Platform xianyu = new Platform();
                xianyu.setName("闲鱼");
                xianyu.setCode(Platform.CODE_XIANYU);
                xianyu.setFeeRate(new BigDecimal("0.016"));
                xianyu.setRemark("默认平台，手续费率1.6%");
                xianyu.setIsDefault(true);
                xianyu.setSortOrder(nextSortOrder());
                platformRepository.insert(xianyu);
                log.info("初始化平台：闲鱼（默认），手续费率1.6%");
            }
            // 私单
            if (platformRepository.findByCode(Platform.CODE_PRIVATE) == null) {
                Platform p = new Platform();
                p.setName("私单");
                p.setCode(Platform.CODE_PRIVATE);
                p.setFeeRate(BigDecimal.ZERO);
                p.setRemark("无平台手续费");
                p.setIsDefault(false);
                p.setSortOrder(nextSortOrder());
                platformRepository.insert(p);
                log.info("初始化平台：私单，手续费率0%");
            }
        } catch (Exception e) {
            log.warn("初始化默认平台失败（表可能尚未创建）：{}", e.getMessage());
        }
    }

    /** 查所有平台 */
    public List<Platform> list() {
        LambdaQueryWrapper<Platform> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Platform::getDeleteStatus, false).orderByAsc(Platform::getSortOrder).orderByDesc(Platform::getCreateTime);
        return platformRepository.selectList(wrapper);
    }

    /** 提交完整父平台 ID 顺序；商户及订单快照不参与重排。 */
    @Transactional
    public void reorder(List<Long> ids) {
        List<Platform> active = list();
        if (ids == null || ids.size() != active.size()) {
            throw new IllegalArgumentException("请提交全部有效平台的排序");
        }
        java.util.Set<Long> expected = active.stream().map(Platform::getId)
                .collect(java.util.stream.Collectors.toSet());
        java.util.Set<Long> submitted = new java.util.HashSet<>(ids);
        if (submitted.size() != ids.size() || !expected.equals(submitted)) {
            throw new IllegalArgumentException("平台排序包含重复或无效项，请刷新后重试");
        }
        for (int index = 0; index < ids.size(); index++) {
            Platform update = new Platform();
            update.setId(ids.get(index));
            update.setSortOrder((index + 1) * 10);
            platformRepository.updateById(update);
        }
    }

    private int nextSortOrder() {
        return list().stream().map(Platform::getSortOrder).filter(java.util.Objects::nonNull)
                .max(Integer::compareTo).orElse(0) + 10;
    }

    /** 新业务使用的平台-商户树；父平台不再承载结算配置。 */
    public List<PlatformTreeVO> tree() {
        return list().stream().map(platform -> {
            PlatformTreeVO node = new PlatformTreeVO();
            node.setId(platform.getId());
            node.setName(platform.getName());
            node.setCode(platform.getCode());
            node.setMerchants(merchantService.listByPlatformId(platform.getId()));
            return node;
        }).collect(java.util.stream.Collectors.toList());
    }

    public PlatformMerchant resolveMerchant(Long platformId, Long merchantId) {
        return merchantService.resolve(platformId, merchantId);
    }

    public PlatformMerchant getMerchantById(Long merchantId) {
        return merchantService.getById(merchantId);
    }

    public PlatformMerchant findDefaultMerchant() {
        return merchantService.findDefault();
    }

    /** 当前归属用户对应的有效运营商户 ID。 */
    public List<Long> findMerchantIdsByOwnerUserIds(List<Long> ownerUserIds) {
        return merchantService.findIdsByOwnerUserIds(ownerUserIds);
    }

    /** 按 ID 查询 */
    public Platform getById(Long id) {
        return platformRepository.selectById(id);
    }

    /** 新增 */
    @Transactional
    public void add(PlatformDTO dto) {
        Platform entity = new Platform();
        entity.setName(dto.getName());
        // code 为空则根据 name 自动生成，否则保留用户输入
        if (dto.getCode() == null || dto.getCode().trim().isEmpty()) {
            entity.setCode(generateCode(dto.getName()));
        } else {
            entity.setCode(dto.getCode().toUpperCase());
        }
        entity.setFeeRate(dto.getFeeRate());
        entity.setRemark(dto.getRemark());
        // 兼容字段只有旧客户端显式传入时才更新；新版父平台表单不再承载默认配置。
        if (dto.getIsDefault() != null) entity.setIsDefault(dto.getIsDefault());
        // 如果设为默认，先取消其他默认
        if (Boolean.TRUE.equals(dto.getIsDefault())) {
            clearDefault();
        }
        entity.setSortOrder(nextSortOrder());
        platformRepository.insert(entity);
    }

    /** 更新 */
    @Transactional
    public void update(PlatformDTO dto) {
        Platform entity = new Platform();
        entity.setId(dto.getId());
        entity.setName(dto.getName());
        // code 为空则根据 name 自动生成，否则保留用户输入
        if (dto.getCode() == null || dto.getCode().trim().isEmpty()) {
            entity.setCode(generateCode(dto.getName()));
        } else {
            entity.setCode(dto.getCode().toUpperCase());
        }
        entity.setFeeRate(dto.getFeeRate());
        entity.setRemark(dto.getRemark());
        // 兼容字段只有旧客户端显式传入时才更新；新版父平台表单不再承载默认配置。
        if (dto.getIsDefault() != null) entity.setIsDefault(dto.getIsDefault());
        // 如果设为默认，先取消其他默认
        if (Boolean.TRUE.equals(dto.getIsDefault())) {
            clearDefault();
        }
        platformRepository.updateById(entity);
    }

    /** 取消所有默认 */
    private void clearDefault() {
        platformRepository.update(null,
                new LambdaUpdateWrapper<Platform>()
                        .set(Platform::getIsDefault, false)
                        .eq(Platform::getDeleteStatus, false)
                        .eq(Platform::getIsDefault, true));
    }

    /** 删除 */
    @Transactional
    public void delete(Long id) {
        if (merchantService.countByPlatformId(id) > 0) {
            List<String> bindings = merchantService.sourceAccountBindingNamesByPlatform(id);
            String suffix = bindings.isEmpty() ? "" : "；其中关联来源店铺：" + String.join("、", bindings);
            throw new IllegalArgumentException("平台下存在有效商户，请先删除商户" + suffix);
        }
        platformRepository.deleteById(id);
    }

    /** 查询默认平台 */
    public Platform findDefault() {
        return platformRepository.selectOne(
                new LambdaQueryWrapper<Platform>()
                        .eq(Platform::getDeleteStatus, false)
                        .eq(Platform::getIsDefault, true)
                        .last("LIMIT 1"));
    }

    /**
     * 回填所有 platform_id 为 null 的历史订单为默认平台。
     * @return 更新的订单数
     */
    @Transactional
    public int backfillOrders() {
        Platform def = findDefault();
        if (def == null) {
            throw new IllegalStateException("未找到默认平台，请先创建默认平台");
        }
        int count = rentalOrderRepository.update(null,
                new LambdaUpdateWrapper<RentalOrder>()
                        .set(RentalOrder::getPlatformId, def.getId())
                        .set(RentalOrder::getPlatformName, def.getName())
                        .set(RentalOrder::getPlatformFeeRate, def.getFeeRate())
                        .isNull(RentalOrder::getPlatformId)
                        .isNull(RentalOrder::getHistorySourceSite)
                        .eq(RentalOrder::getDeleteStatus, false));
        log.info("回填历史订单平台：将 {} 条订单设为默认平台【{}】", count, def.getName());
        int feeCount = backfillFeeRates();
        log.info("回填历史订单平台费率：共更新 {} 条订单", feeCount);
        return count;
    }

    /**
     * 回填所有 platform_fee_rate 为 null 的历史订单（已有 platform_id 但缺费率）。
     */
    @Transactional
    public int backfillFeeRates() {
        int count = 0;
        List<RentalOrder> orders = rentalOrderRepository.selectList(
                new LambdaQueryWrapper<RentalOrder>()
                        .isNull(RentalOrder::getPlatformFeeRate)
                        .isNotNull(RentalOrder::getPlatformId)
                        .isNull(RentalOrder::getHistorySourceSite)
                        .eq(RentalOrder::getDeleteStatus, false));
        for (RentalOrder o : orders) {
            BigDecimal rate = getFeeRateByPlatformId(o.getPlatformId());
            if (rate != null) {
                rentalOrderRepository.update(null,
                        new LambdaUpdateWrapper<RentalOrder>()
                                .set(RentalOrder::getPlatformFeeRate, rate)
                                .isNull(RentalOrder::getHistorySourceSite)
                                .eq(RentalOrder::getId, o.getId()));
                count++;
            }
        }
        log.info("回填历史订单平台费率：共更新 {} 条订单", count);
        return count;
    }

    /** 根据代码获取平台 */
    public Platform findByCode(String code) {
        return platformRepository.findByCode(code);
    }

    /** 根据代码获取手续费率，查不到返回 0 */
    public BigDecimal getFeeRateByCode(String code) {
        Platform p = platformRepository.findByCode(code);
        return p != null && p.getFeeRate() != null ? p.getFeeRate() : BigDecimal.ZERO;
    }

    /** 根据ID获取手续费率，查不到返回 0 */
    public BigDecimal getFeeRateByPlatformId(Long platformId) {
        if (platformId == null) return BigDecimal.ZERO;
        Platform p = platformRepository.selectById(platformId);
        return p != null && p.getFeeRate() != null ? p.getFeeRate() : BigDecimal.ZERO;
    }

    /** 根据平台名称自动生成 code（拼音首字母，大写） */
    private String generateCode(String name) {
        if (name == null || name.trim().isEmpty()) {
            throw new IllegalArgumentException("平台名称不能为空");
        }
        StringBuilder sb = new StringBuilder();
        for (char c : name.toCharArray()) {
            if (Character.toString(c).matches("[\\u4E00-\\u9FA5]")) {
                String[] pinyins = PinyinHelper.toHanyuPinyinStringArray(c);
                if (pinyins != null && pinyins.length > 0) {
                    sb.append(Character.toUpperCase(pinyins[0].charAt(0)));
                }
            } else if (Character.isLetterOrDigit(c)) {
                sb.append(Character.toUpperCase(c));
            }
        }
        return sb.toString();
    }
}
