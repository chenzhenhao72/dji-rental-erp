package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.entity.Authority;
import com.dji.entity.RoleAuthority;
import com.dji.entity.UserRole;
import com.dji.repository.AuthorityRepository;
import com.dji.repository.RoleAuthorityRepository;
import com.dji.repository.UserRoleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class RoleAuthorityService {

    private final RoleAuthorityRepository roleAuthorityRepository;
    private final AuthorityRepository authorityRepository;
    private final UserRoleRepository userRoleRepository;
    private final PermissionCacheService permissionCacheService;

    public Set<Long> getAuthorityIdsByRoleId(Long roleId) {
        return roleAuthorityRepository.selectList(
                new LambdaQueryWrapper<RoleAuthority>()
                        .eq(RoleAuthority::getRoleId, roleId))
                .stream()
                .map(RoleAuthority::getAuthorityId)
                .collect(Collectors.toSet());
    }

    @Transactional
    public void assignAuthorities(Long roleId, List<Long> authorityIds) {
        roleAuthorityRepository.deletePhysicalByRoleId(roleId);
        for (Long aid : authorityIds) {
            RoleAuthority ra = new RoleAuthority();
            ra.setRoleId(roleId);
            ra.setAuthorityId(aid);
            ra.setDeleteStatus(false);
            roleAuthorityRepository.insert(ra);
        }
        List<UserRole> userRoles = userRoleRepository.selectList(
                new LambdaQueryWrapper<UserRole>()
                        .eq(UserRole::getRoleId, roleId));
        for (UserRole ur : userRoles) {
            permissionCacheService.evictUser(ur.getUserId());
        }
    }

    public Set<String> getPermissionsByUserId(Long userId) {
        return authorityRepository.findPermissionsByUserId(userId);
    }
}
