package com.dji.service;

import cn.hutool.core.lang.Assert;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.entity.Authority;
import com.dji.repository.AuthorityRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AuthorityService {

    private final AuthorityRepository authorityRepository;
    private final PermissionCacheService permissionCacheService;

    private static final Set<String> PROTECTED_MODULES = new HashSet<>(Arrays.asList("authority", "role"));

    public List<Authority> tree() {
        List<Authority> all = authorityRepository.selectList(
                new LambdaQueryWrapper<Authority>()
                        .eq(Authority::getDeleteStatus, false)
                        .orderByAsc(Authority::getSort));
        return buildTree(all, 0L);
    }

    public Authority getById(Long id) {
        Authority a = authorityRepository.selectById(id);
        Assert.notNull(a, "权限不存在");
        return a;
    }

    @Transactional
    public void add(Authority authority) {
        authority.setStatus(true);
        authorityRepository.insert(authority);
        permissionCacheService.clearAll();
    }

    @Transactional
    public void update(Authority authority) {
        getById(authority.getId());
        authorityRepository.updateById(authority);
        permissionCacheService.clearAll();
    }

    @Transactional
    public void toggleStatus(Long id, Boolean status) {
        Authority a = getById(id);

        // 禁止禁用系统核心模块（权限管理、角色管理）
        if (!status && isProtected(a)) {
            throw new IllegalArgumentException("系统核心权限不可禁用");
        }

        if (a.getType() == 1) {
            // 一级模块 — 级联所有子权限
            a.setStatus(status);
            authorityRepository.updateById(a);
            List<Authority> children = authorityRepository.selectList(
                    new LambdaQueryWrapper<Authority>()
                            .eq(Authority::getParentId, id)
                            .eq(Authority::getDeleteStatus, false));
            for (Authority child : children) {
                child.setStatus(status);
                authorityRepository.updateById(child);
            }
        } else {
            // 叶子权限 — 联动父模块
            a.setStatus(status);
            authorityRepository.updateById(a);
            Authority parent = authorityRepository.selectById(a.getParentId());
            if (parent == null) return;
            if (status) {
                // 启用某个子权限 → 父模块也必须启用
                if (!parent.getStatus()) {
                    parent.setStatus(true);
                    authorityRepository.updateById(parent);
                }
            } else {
                // 禁用某个子权限 → 检查同组是否全禁，全禁则禁用父模块
                long active = authorityRepository.selectCount(
                        new LambdaQueryWrapper<Authority>()
                                .eq(Authority::getParentId, parent.getId())
                                .eq(Authority::getStatus, true)
                                .eq(Authority::getDeleteStatus, false));
                if (active == 0) {
                    parent.setStatus(false);
                    authorityRepository.updateById(parent);
                }
            }
        }
        permissionCacheService.clearAll();
    }

    @Transactional
    public void delete(Long id) {
        getById(id);
        boolean hasChildren = authorityRepository.selectCount(
                new LambdaQueryWrapper<Authority>()
                        .eq(Authority::getParentId, id)
                        .eq(Authority::getDeleteStatus, false)) > 0;
        Assert.isFalse(hasChildren, "存在子权限，无法删除");
        authorityRepository.deleteById(id);
        permissionCacheService.clearAll();
    }

    private boolean isProtected(Authority a) {
        String perm = a.getPermission();
        if (perm != null && PROTECTED_MODULES.contains(perm.replace(":*", ""))) {
            return true;
        }
        if (a.getParentId() != null && a.getParentId() != 0L) {
            Authority parent = authorityRepository.selectById(a.getParentId());
            if (parent != null) return isProtected(parent);
        }
        return false;
    }

    private List<Authority> buildTree(List<Authority> flat, Long parentId) {
        List<Authority> roots = flat.stream()
                .filter(a -> a.getParentId() != null && a.getParentId().equals(parentId))
                .sorted(Comparator.comparingInt(a -> a.getSort() != null ? a.getSort() : 0))
                .collect(Collectors.toList());
        for (Authority node : roots) {
            if (node.getId() == null || node.getId() == 0L) continue;
            List<Authority> children = buildTree(flat, node.getId());
            if (!children.isEmpty()) {
                node.setChildren(children);
            }
        }
        return roots;
    }
}
