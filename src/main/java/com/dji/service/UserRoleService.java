package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.entity.Role;
import com.dji.entity.UserRole;
import com.dji.repository.RoleRepository;
import com.dji.repository.UserRoleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class UserRoleService {

    private final UserRoleRepository userRoleRepository;
    private final RoleRepository roleRepository;
    private final PermissionCacheService permissionCacheService;

    public List<Role> getRolesByUserId(Long userId) {
        return roleRepository.findByUserId(userId);
    }

    public Set<Long> getRoleIdsByUserId(Long userId) {
        return userRoleRepository.selectList(
                new LambdaQueryWrapper<UserRole>()
                        .eq(UserRole::getUserId, userId))
                .stream()
                .map(UserRole::getRoleId)
                .collect(Collectors.toSet());
    }

    @Transactional
    public void assignRoles(Long userId, List<Long> roleIds) {
        userRoleRepository.deletePhysicalByUserId(userId);
        for (Long rid : roleIds) {
            UserRole ur = new UserRole();
            ur.setUserId(userId);
            ur.setRoleId(rid);
            ur.setDeleteStatus(false);
            userRoleRepository.insert(ur);
        }
        permissionCacheService.evictUser(userId);
        permissionCacheService.evictUserRoles(userId);
    }
}
