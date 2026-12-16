package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.dji.common.dto.DepositPlatformDTO;
import com.dji.common.vo.DepositPlatformTreeVO;
import com.dji.entity.DepositPlatform;
import com.dji.entity.DepositPlatformMerchant;
import com.dji.entity.RentalOrder;
import com.dji.repository.DepositPlatformRepository;
import com.dji.repository.RentalOrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.sourceforge.pinyin4j.PinyinHelper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.PostConstruct;
import java.math.BigDecimal;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class DepositPlatformService {

    private final DepositPlatformRepository depositPlatformRepository;
    private final RentalOrderRepository rentalOrderRepository;
    private final DepositPlatformMerchantService merchantService;

    @PostConstruct
    public void initDefault() {
        try {
            if (depositPlatformRepository.findByCode(DepositPlatform.CODE_NIUNIU) == null) {
                DepositPlatform p = new DepositPlatform();
                p.setName("牛牛免押");
                p.setCode(DepositPlatform.CODE_NIUNIU);
                p.setFeeRate(new BigDecimal("0.016"));
                p.setFixedFee(BigDecimal.ZERO.setScale(3));
                p.setRemark("默认免押平台，手续费率1.6%");
                p.setIsDefault(true);
                p.setSortOrder(nextSortOrder());
                depositPlatformRepository.insert(p);
                log.info("初始化免押平台：牛牛免押（默认），手续费率1.6%");
            }
            // 双重检查而不是只查 code：redeploy.sh 先重建容器（触发这里）再跑数据库迁移，
            // 如果运营之前手动建过一个名字带"身份证"、code 还不是 SFZ 的平台，这里单靠
            // findByCode(SFZ) 会在迁移的"统一 code"那条 UPDATE 跑到之前误判成"不存在"，
            // 插出一条重复的。按名称模糊查一次兜底，两边都查不到才真的插入。
            if (depositPlatformRepository.findByCode(DepositPlatform.CODE_ID_CARD) == null
                    && depositPlatformRepository.findByNameLike("身份证") == null) {
                DepositPlatform p = new DepositPlatform();
                p.setName("身份证免押");
                p.setCode(DepositPlatform.CODE_ID_CARD);
                p.setFeeRate(BigDecimal.ZERO);
                p.setFixedFee(BigDecimal.ZERO.setScale(3));
                p.setRemark("运营人工核验身份证号，牛牛免押走不通时的替代方案");
                p.setIsDefault(false);
                p.setSortOrder(nextSortOrder());
                depositPlatformRepository.insert(p);
                log.info("初始化免押平台：身份证免押，手续费率0%");
            }
        } catch (Exception e) {
            log.warn("初始化默认免押平台失败（表可能尚未创建）：{}", e.getMessage());
        }
    }

    public List<DepositPlatform> list() {
        LambdaQueryWrapper<DepositPlatform> w = new LambdaQueryWrapper<>();
        w.eq(DepositPlatform::getDeleteStatus, false).orderByAsc(DepositPlatform::getSortOrder).orderByDesc(DepositPlatform::getCreateTime);
        return depositPlatformRepository.selectList(w);
    }

    /** 提交完整父平台 ID 顺序；商户及订单快照不参与重排。 */
    @Transactional
    public void reorder(List<Long> ids) {
        List<DepositPlatform> active = list();
        if (ids == null || ids.size() != active.size()) {
            throw new IllegalArgumentException("请提交全部有效免押平台的排序");
        }
        java.util.Set<Long> expected = active.stream().map(DepositPlatform::getId)
                .collect(java.util.stream.Collectors.toSet());
        java.util.Set<Long> submitted = new java.util.HashSet<>(ids);
        if (submitted.size() != ids.size() || !expected.equals(submitted)) {
            throw new IllegalArgumentException("免押平台排序包含重复或无效项，请刷新后重试");
        }
        for (int index = 0; index < ids.size(); index++) {
            DepositPlatform update = new DepositPlatform();
            update.setId(ids.get(index));
            update.setSortOrder((index + 1) * 10);
            depositPlatformRepository.updateById(update);
        }
    }

    private int nextSortOrder() {
        return list().stream().map(DepositPlatform::getSortOrder).filter(java.util.Objects::nonNull)
                .max(Integer::compareTo).orElse(0) + 10;
    }

    public List<DepositPlatformTreeVO> tree() {
        return list().stream().map(platform -> {
            DepositPlatformTreeVO node = new DepositPlatformTreeVO();
            node.setId(platform.getId());
            node.setName(platform.getName());
            node.setCode(platform.getCode());
            node.setFixedFee(platform.getFixedFee() == null ? BigDecimal.ZERO.setScale(3) : platform.getFixedFee());
            node.setMerchants(merchantService.listByPlatformId(platform.getId()));
            return node;
        }).collect(java.util.stream.Collectors.toList());
    }

    public DepositPlatformMerchant resolveMerchant(Long platformId, Long merchantId) {
        return merchantService.resolve(platformId, merchantId);
    }

    public DepositPlatformMerchant getMerchantById(Long merchantId) {
        return merchantService.getById(merchantId);
    }

    public DepositPlatformMerchant findDefaultMerchant() {
        return merchantService.findDefault();
    }

    /** 闲鱼自动回填按卖家店铺归属用户在指定免押平台下解析商户，不使用全局默认值。 */
    public List<DepositPlatformMerchant> listMerchantsByPlatformId(Long platformId) {
        return merchantService.listByPlatformId(platformId);
    }

    public DepositPlatform getById(Long id) {
        return depositPlatformRepository.selectById(id);
    }

    @Transactional
    public void add(DepositPlatformDTO dto) {
        DepositPlatform entity = new DepositPlatform();
        entity.setName(dto.getName());
        if (dto.getCode() == null || dto.getCode().trim().isEmpty()) {
            entity.setCode(generateCode(dto.getName()));
        } else {
            entity.setCode(dto.getCode().toUpperCase());
        }
        entity.setFeeRate(dto.getFeeRate());
        entity.setFixedFee(normalizeFixedFee(dto.getFixedFee()));
        entity.setRemark(dto.getRemark());
        // 兼容字段只有旧客户端显式传入时才更新；新版父平台表单不再承载默认配置。
        if (dto.getIsDefault() != null) entity.setIsDefault(dto.getIsDefault());
        if (Boolean.TRUE.equals(dto.getIsDefault())) {
            clearDefault();
        }
        entity.setSortOrder(nextSortOrder());
        depositPlatformRepository.insert(entity);
    }

    @Transactional
    public void update(DepositPlatformDTO dto) {
        DepositPlatform entity = new DepositPlatform();
        entity.setId(dto.getId());
        entity.setName(dto.getName());
        if (dto.getCode() == null || dto.getCode().trim().isEmpty()) {
            entity.setCode(generateCode(dto.getName()));
        } else {
            entity.setCode(dto.getCode().toUpperCase());
        }
        entity.setFeeRate(dto.getFeeRate());
        if (dto.getFixedFee() != null) entity.setFixedFee(normalizeFixedFee(dto.getFixedFee()));
        entity.setRemark(dto.getRemark());
        // 兼容字段只有旧客户端显式传入时才更新；新版父平台表单不再承载默认配置。
        if (dto.getIsDefault() != null) entity.setIsDefault(dto.getIsDefault());
        if (Boolean.TRUE.equals(dto.getIsDefault())) {
            clearDefault();
        }
        depositPlatformRepository.updateById(entity);
    }

    private void clearDefault() {
        depositPlatformRepository.update(null,
                new LambdaUpdateWrapper<DepositPlatform>()
                        .set(DepositPlatform::getIsDefault, false)
                        .eq(DepositPlatform::getDeleteStatus, false)
                        .eq(DepositPlatform::getIsDefault, true));
    }

    private BigDecimal normalizeFixedFee(BigDecimal fee) {
        if (fee == null) return BigDecimal.ZERO.setScale(3);
        BigDecimal normalized = fee.stripTrailingZeros();
        int scale = Math.max(normalized.scale(), 0);
        int integerDigits = Math.max(normalized.precision() - normalized.scale(), 0);
        if (fee.compareTo(BigDecimal.ZERO) < 0 || scale > 3 || integerDigits > 9) {
            throw new IllegalArgumentException("每单固定免押费用须为0至999999999.999元，最多三位小数");
        }
        return fee.setScale(3, java.math.RoundingMode.UNNECESSARY);
    }

    @Transactional
    public void delete(Long id) {
        if (merchantService.countByPlatformId(id) > 0) {
            throw new IllegalArgumentException("免押平台下存在有效商户，请先删除商户");
        }
        depositPlatformRepository.deleteById(id);
    }

    public DepositPlatform findByCode(String code) {
        return depositPlatformRepository.findByCode(code);
    }

    public DepositPlatform findDefault() {
        return depositPlatformRepository.selectOne(
                new LambdaQueryWrapper<DepositPlatform>()
                        .eq(DepositPlatform::getDeleteStatus, false)
                        .eq(DepositPlatform::getIsDefault, true)
                        .last("LIMIT 1"));
    }

    @Transactional
    public int backfillOrders() {
        DepositPlatform def = findDefault();
        if (def == null) {
            throw new IllegalStateException("未找到默认免押平台，请先创建默认免押平台");
        }
        // 确保 XIANYU_CASH 平台存在（闲鱼现金押金，费率 0%）
        DepositPlatform cash = depositPlatformRepository.findByCode(DepositPlatform.CODE_XIANYU_CASH);
        if (cash == null) {
            cash = new DepositPlatform();
            cash.setName("闲鱼现金");
            cash.setCode(DepositPlatform.CODE_XIANYU_CASH);
            cash.setFeeRate(BigDecimal.ZERO);
            cash.setRemark("闲鱼现金押金（设备官网定价+2年随心换），免押金服务费");
            cash.setIsDefault(false);
            cash.setSortOrder(nextSortOrder());
                depositPlatformRepository.insert(cash);
            log.info("创建免押平台：闲鱼现金，费率 0%");
        }

        int total = 0;
        // 1. 闲鱼现金押金（原 deposit_type = CASH）→ XIANYU_CASH
        total += rentalOrderRepository.update(null,
                new LambdaUpdateWrapper<RentalOrder>()
                        .set(RentalOrder::getDepositPlatformId, cash.getId())
                        .set(RentalOrder::getDepositPlatformName, cash.getName())
                        .set(RentalOrder::getDepositFeeRate, cash.getFeeRate())
                        .isNull(RentalOrder::getDepositPlatformId)
                        .isNull(RentalOrder::getHistorySourceSite)
                        .eq(RentalOrder::getDeleteStatus, false)
                        .eq(RentalOrder::getDepositType, "CASH"));
        // 2. 支付宝免押码（原 deposit_type = FREE / NIUNIU）→ 默认免押平台
        total += rentalOrderRepository.update(null,
                new LambdaUpdateWrapper<RentalOrder>()
                        .set(RentalOrder::getDepositPlatformId, def.getId())
                        .set(RentalOrder::getDepositPlatformName, def.getName())
                        .set(RentalOrder::getDepositFeeRate, def.getFeeRate())
                        .isNull(RentalOrder::getDepositPlatformId)
                        .isNull(RentalOrder::getHistorySourceSite)
                        .eq(RentalOrder::getDeleteStatus, false)
                        .and(w -> w.eq(RentalOrder::getDepositType, "FREE")
                                .or().eq(RentalOrder::getDepositType, "NIUNIU")));
        // 3. 其他没有押金平台的订单 → 默认免押平台
        total += rentalOrderRepository.update(null,
                new LambdaUpdateWrapper<RentalOrder>()
                        .set(RentalOrder::getDepositPlatformId, def.getId())
                        .set(RentalOrder::getDepositPlatformName, def.getName())
                        .set(RentalOrder::getDepositFeeRate, def.getFeeRate())
                        .isNull(RentalOrder::getDepositPlatformId)
                        .isNull(RentalOrder::getHistorySourceSite)
                        .eq(RentalOrder::getDeleteStatus, false));
        log.info("回填历史订单免押平台：共更新 {} 条订单", total);
        return total;
    }

    public BigDecimal getFeeRateByDepositPlatformId(Long depositPlatformId) {
        if (depositPlatformId == null) return BigDecimal.ZERO;
        DepositPlatform p = depositPlatformRepository.selectById(depositPlatformId);
        return p != null && p.getFeeRate() != null ? p.getFeeRate() : BigDecimal.ZERO;
    }

    private String generateCode(String name) {
        if (name == null || name.trim().isEmpty()) {
            throw new IllegalArgumentException("免押平台名称不能为空");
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
