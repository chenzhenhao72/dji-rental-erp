package com.dji.service;

import cn.hutool.core.lang.Assert;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dji.common.PageDTO;
import com.dji.common.PageVO;
import com.dji.entity.Role;
import com.dji.repository.RoleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class RoleService {

    private final RoleRepository roleRepository;
    private final PermissionCacheService permissionCacheService;

    public PageVO<Role> page(PageDTO dto) {
        Page<Role> page = new Page<>(dto.getCurrent(), dto.getSize());
        LambdaQueryWrapper<Role> wrapper = new LambdaQueryWrapper<>();
        if (dto.getKeyword() != null && !dto.getKeyword().isEmpty()) {
            wrapper.like(Role::getName, dto.getKeyword())
                    .or()
                    .like(Role::getCode, dto.getKeyword());
        }
        wrapper.eq(Role::getDeleteStatus, false);
        wrapper.orderByAsc(Role::getSort);
        Page<Role> result = roleRepository.selectPage(page, wrapper);
        return PageVO.of(result);
    }

    public List<Role> listAll() {
        return roleRepository.findAllActive();
    }

    public Role getById(Long id) {
        Role role = roleRepository.selectById(id);
        Assert.notNull(role, "角色不存在");
        return role;
    }

    @Transactional
    public void add(Role role) {
        role.setStatus(true);
        roleRepository.insert(role);
        permissionCacheService.clearAll();
    }

    @Transactional
    public void update(Role role) {
        getById(role.getId());
        roleRepository.updateById(role);
        permissionCacheService.clearAll();
    }

    @Transactional
    public void delete(Long id) {
        Role role = getById(id);
        role.setDeleteStatus(true);
        roleRepository.updateById(role);
        permissionCacheService.clearAll();
    }
}
