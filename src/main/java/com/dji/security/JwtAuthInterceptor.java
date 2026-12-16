package com.dji.security;

import com.dji.common.Result;
import com.dji.entity.Role;
import com.dji.entity.User;
import com.dji.repository.AuthorityRepository;
import com.dji.repository.RoleRepository;
import com.dji.repository.UserRepository;
import com.dji.service.PermissionCacheService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class JwtAuthInterceptor implements HandlerInterceptor {

    private final TokenService tokenService;
    private final ObjectMapper objectMapper;
    private final AuthorityRepository authorityRepository;
    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PermissionCacheService permissionCacheService;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if (!(handler instanceof HandlerMethod)) {
            return true;
        }

        LoginUser loginUser = tokenService.getLoginUser(request);
        if (loginUser == null) {
            writeUnauthorized(response, "未登录或Token已失效");
            return false;
        }

        // 检查用户是否仍有效（状态变更实时生效）
        Boolean[] statusArr = permissionCacheService.getCachedUserStatus(loginUser.getId());
        if (statusArr == null) {
            User user = userRepository.findById(loginUser.getId());
            if (user == null || user.getDeleteStatus() || !Boolean.TRUE.equals(user.getStatus())) {
                tokenService.deleteToken(loginUser);
                writeUnauthorized(response, "账号已被禁用");
                return false;
            }
            permissionCacheService.cacheUserStatus(loginUser.getId(), user.getDeleteStatus(), user.getStatus());
        } else if (Boolean.TRUE.equals(statusArr[0]) || !Boolean.TRUE.equals(statusArr[1])) {
            tokenService.deleteToken(loginUser);
            writeUnauthorized(response, "账号已被禁用");
            return false;
        }

        request.setAttribute("loginUser", loginUser);

        Set<String> permissions = permissionCacheService.getCachedPermissions(loginUser.getId());
        if (permissions == null) {
            permissions = authorityRepository.findPermissionsByUserId(loginUser.getId());
            permissionCacheService.cachePermissions(loginUser.getId(), permissions);
        }
        request.setAttribute("permissions", permissions);

        List<Role> roles = permissionCacheService.getCachedUserRoles(loginUser.getId());
        if (roles == null) {
            roles = roleRepository.findByUserId(loginUser.getId());
            permissionCacheService.cacheUserRoles(loginUser.getId(), roles);
        }
        request.setAttribute("roles", roles);

        return true;
    }

    private void writeUnauthorized(HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Cache-Control", "no-store");
        objectMapper.writeValue(response.getWriter(), Result.unauthorized(message));
    }
}
