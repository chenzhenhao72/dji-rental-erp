package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.dji.entity.XianguanjiaSenderAddress;
import com.dji.repository.XianguanjiaSenderAddressRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 闲管家发货地址库管理（按店铺维护，一个店铺可以挂多个）。
 */
@Service
@RequiredArgsConstructor
public class XianguanjiaSenderAddressService {

    private final XianguanjiaSenderAddressRepository addressRepository;

    /** 供发货表单下拉用：只看启用的，按 sort/id 排，默认地址排最前面方便预选。 */
    public List<XianguanjiaSenderAddress> listEnabledByAccount(Long accountId) {
        return addressRepository.selectList(new LambdaQueryWrapper<XianguanjiaSenderAddress>()
                .eq(XianguanjiaSenderAddress::getAccountId, accountId)
                .eq(XianguanjiaSenderAddress::getEnabled, true)
                .orderByDesc(XianguanjiaSenderAddress::getIsDefault)
                .orderByAsc(XianguanjiaSenderAddress::getSort)
                .orderByAsc(XianguanjiaSenderAddress::getId));
    }

    /** 管理页用：该店铺全部地址（含停用的）。 */
    public List<XianguanjiaSenderAddress> listByAccount(Long accountId) {
        return addressRepository.selectList(new LambdaQueryWrapper<XianguanjiaSenderAddress>()
                .eq(XianguanjiaSenderAddress::getAccountId, accountId)
                .orderByDesc(XianguanjiaSenderAddress::getIsDefault)
                .orderByAsc(XianguanjiaSenderAddress::getSort)
                .orderByAsc(XianguanjiaSenderAddress::getId));
    }

    public XianguanjiaSenderAddress requireById(Long id) {
        XianguanjiaSenderAddress address = addressRepository.selectById(id);
        if (address == null) {
            throw new IllegalArgumentException("发货地址不存在（id=" + id + "）");
        }
        return address;
    }

    @Transactional
    public XianguanjiaSenderAddress create(Long accountId, String label, String contactName, String contactMobile,
                                            String provName, String cityName, String areaName, String address,
                                            Boolean isDefault) {
        validate(label, contactName, contactMobile, provName, cityName, areaName, address);
        XianguanjiaSenderAddress entity = new XianguanjiaSenderAddress();
        entity.setAccountId(accountId);
        entity.setLabel(label.trim());
        entity.setContactName(contactName.trim());
        entity.setContactMobile(contactMobile.trim());
        entity.setProvName(provName.trim());
        entity.setCityName(cityName.trim());
        entity.setAreaName(areaName.trim());
        entity.setAddress(address.trim());
        entity.setSort(0);
        entity.setEnabled(true);
        // 该店铺第一个地址自动设为默认，不然发货表单默认选中会是空的
        boolean hasExisting = !listByAccount(accountId).isEmpty();
        entity.setIsDefault(Boolean.TRUE.equals(isDefault) || !hasExisting);
        addressRepository.insert(entity);
        if (Boolean.TRUE.equals(entity.getIsDefault())) {
            clearOtherDefaults(accountId, entity.getId());
        }
        return entity;
    }

    @Transactional
    public XianguanjiaSenderAddress update(Long id, String label, String contactName, String contactMobile,
                                            String provName, String cityName, String areaName, String address,
                                            Boolean enabled) {
        XianguanjiaSenderAddress entity = requireById(id);
        if (label != null || contactName != null || contactMobile != null
                || provName != null || cityName != null || areaName != null || address != null) {
            validate(
                    label != null ? label : entity.getLabel(),
                    contactName != null ? contactName : entity.getContactName(),
                    contactMobile != null ? contactMobile : entity.getContactMobile(),
                    provName != null ? provName : entity.getProvName(),
                    cityName != null ? cityName : entity.getCityName(),
                    areaName != null ? areaName : entity.getAreaName(),
                    address != null ? address : entity.getAddress());
        }
        if (StringUtils.hasText(label)) entity.setLabel(label.trim());
        if (StringUtils.hasText(contactName)) entity.setContactName(contactName.trim());
        if (StringUtils.hasText(contactMobile)) entity.setContactMobile(contactMobile.trim());
        if (StringUtils.hasText(provName)) entity.setProvName(provName.trim());
        if (StringUtils.hasText(cityName)) entity.setCityName(cityName.trim());
        if (StringUtils.hasText(areaName)) entity.setAreaName(areaName.trim());
        if (StringUtils.hasText(address)) entity.setAddress(address.trim());
        if (enabled != null) entity.setEnabled(enabled);
        addressRepository.updateById(entity);
        return entity;
    }

    @Transactional
    public void setDefault(Long id) {
        XianguanjiaSenderAddress entity = requireById(id);
        addressRepository.update(null, new LambdaUpdateWrapper<XianguanjiaSenderAddress>()
                .eq(XianguanjiaSenderAddress::getId, id)
                .set(XianguanjiaSenderAddress::getIsDefault, true));
        clearOtherDefaults(entity.getAccountId(), id);
    }

    public void delete(Long id) {
        requireById(id);
        addressRepository.deleteById(id);
    }

    private void clearOtherDefaults(Long accountId, Long keepId) {
        addressRepository.update(null, new LambdaUpdateWrapper<XianguanjiaSenderAddress>()
                .eq(XianguanjiaSenderAddress::getAccountId, accountId)
                .ne(XianguanjiaSenderAddress::getId, keepId)
                .set(XianguanjiaSenderAddress::getIsDefault, false));
    }

    private static void validate(String label, String contactName, String contactMobile,
                                  String provName, String cityName, String areaName, String address) {
        if (!StringUtils.hasText(label)) throw new IllegalArgumentException("备注名不能为空");
        if (!StringUtils.hasText(contactName)) throw new IllegalArgumentException("寄件人姓名不能为空");
        if (!StringUtils.hasText(contactMobile)) throw new IllegalArgumentException("寄件人手机号不能为空");
        if (!StringUtils.hasText(provName)) throw new IllegalArgumentException("寄件省份不能为空");
        if (!StringUtils.hasText(cityName)) throw new IllegalArgumentException("寄件城市不能为空");
        if (!StringUtils.hasText(areaName)) throw new IllegalArgumentException("寄件区县不能为空");
        if (!StringUtils.hasText(address)) throw new IllegalArgumentException("寄件详细地址不能为空");
    }
}
