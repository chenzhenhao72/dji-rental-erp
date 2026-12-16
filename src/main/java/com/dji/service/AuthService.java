package com.dji.service;

import cn.hutool.crypto.SecureUtil;
import com.dji.common.dto.LoginDTO;
import com.dji.common.util.PasswordEncoder;
import com.dji.common.vo.LoginVO;
import com.dji.common.vo.MenuVO;
import com.dji.entity.Authority;
import com.dji.entity.Role;
import com.dji.entity.User;
import com.dji.repository.AuthorityRepository;
import com.dji.repository.RoleRepository;
import com.dji.repository.UserRepository;
import com.dji.security.LoginUser;
import com.dji.security.TokenService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final TokenService tokenService;
    private final AuthorityRepository authorityRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final CaptchaService captchaService;
    private final PermissionCacheService permissionCacheService;

    public LoginVO login(LoginDTO dto) {
        String username = dto.getUsername() == null ? "" : dto.getUsername().trim();
        String rawPassword = dto.getPassword() == null ? "" : dto.getPassword();
        String password = rawPassword.trim();

        if (username.isEmpty() || password.isEmpty()) {
            throw new IllegalArgumentException("用户名或密码不能为空");
        }
        dto.setUsername(username);
        dto.setPassword(password);

        if (captchaService.isEnabled() && !captchaService.verify(dto.getCaptchaId(), dto.getCaptchaCode())) {
            throw new IllegalArgumentException("验证码错误");
        }
        User user = userRepository.findByUsername(username);
        if (user == null) {
            throw new IllegalArgumentException("用户名或密码错误");
        }
        if (!user.getStatus()) {
            throw new IllegalArgumentException("账号已被禁用");
        }
        if (!passwordEncoder.matches(dto.getPassword(), user.getPassword())) {
            String shaPassword = SecureUtil.sha256(dto.getPassword());
            if (!shaPassword.equals(user.getPassword())) {
                throw new IllegalArgumentException("用户名或密码错误");
            }
            user.setPassword(passwordEncoder.encode(dto.getPassword()));
            userRepository.updateById(user);
        }

        LoginUser loginUser = new LoginUser();
        loginUser.setId(user.getId());
        loginUser.setUsername(user.getUsername());
        loginUser.setName(user.getName());
        String token = tokenService.createToken(loginUser);

        Set<String> permissions = authorityRepository.findPermissionsByUserId(user.getId());
        List<Authority> menuAuths = authorityRepository.findMenusByUserId(user.getId());
        List<MenuVO> menus = buildMenuTree(menuAuths);

        LoginVO vo = new LoginVO();
        vo.setId(user.getId());
        vo.setUsername(user.getUsername());
        vo.setName(user.getName());
        vo.setAvatar(user.getAvatar());
        vo.setAccessToken(token);
        vo.setPermissions(new ArrayList<>(permissions));
        vo.setMenus(menus);
        List<Role> roles = roleRepository.findByUserId(user.getId());
        vo.setRoleNames(roles.stream().map(Role::getName).distinct().collect(Collectors.toList()));

        permissionCacheService.cacheUserStatus(user.getId(), user.getDeleteStatus(), user.getStatus());
        permissionCacheService.cacheUserRoles(user.getId(), roles);
        // 权限缓存也要一并刷新。少了这一行，登录返回的是刚查库的新权限，
        // 而后续每个请求走 JwtAuthInterceptor 拿的仍是缓存里那份旧的（TTL 1 小时），
        // 于是「重新登录」这个所有人的第一反应完全不起作用——
        // 权限明明在库里、也授权了，界面上就是不生效，而且没有任何报错。
        permissionCacheService.cachePermissions(user.getId(), permissions);

        return vo;
    }

    public void logout(LoginUser loginUser) {
        tokenService.deleteToken(loginUser);
        // 顺手清掉这个人的权限/状态/角色缓存。
        // 登录那边已经会覆盖，这里再清一次是给「退出重新登录」兜底：
        // 那是所有人遇到权限问题的第一反应，它必须真的有效。
        if (loginUser != null && loginUser.getId() != null) {
            permissionCacheService.evictUser(loginUser.getId());
            permissionCacheService.evictUserStatusRoles(loginUser.getId());
        }
    }

    private List<MenuVO> buildMenuTree(List<Authority> authorities) {
        Map<Long, List<Authority>> parentMap = authorities.stream()
                .collect(Collectors.groupingBy(a -> a.getParentId() != null ? a.getParentId() : 0L));
        List<MenuVO> result = new ArrayList<>();
        List<Authority> roots = parentMap.getOrDefault(0L, Collections.emptyList());
        roots.sort(Comparator.comparingInt(a -> a.getSort() != null ? a.getSort() : 0));
        for (Authority root : roots) {
            result.add(toMenuVO(root, parentMap));
        }
        return result;
    }

    private MenuVO toMenuVO(Authority authority, Map<Long, List<Authority>> parentMap) {
        MenuVO vo = new MenuVO();
        vo.setId(authority.getId());
        vo.setName(authority.getName());
        vo.setPath(authority.getPath());
        vo.setIcon(authority.getIcon());
        List<Authority> children = parentMap.getOrDefault(authority.getId(), Collections.emptyList());
        if (!children.isEmpty()) {
            children.sort(Comparator.comparingInt(a -> a.getSort() != null ? a.getSort() : 0));
            vo.setChildren(children.stream()
                    .map(c -> toMenuVO(c, parentMap))
                    .collect(Collectors.toList()));
        }
        return vo;
    }
}
