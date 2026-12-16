package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dji.common.PageDTO;
import com.dji.common.PageVO;
import com.dji.common.dto.UserDTO;
import com.dji.common.dto.ProfileUpdateDTO;
import com.dji.entity.User;
import com.dji.common.util.PasswordEncoder;
import com.dji.repository.UserRepository;
import cn.hutool.crypto.SecureUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class UserService {

    private static final Pattern PASSWORD_PATTERN = Pattern.compile(
        "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[!@#$%^&*()_+\\-=\\[\\]{};':\"\\\\|,.<>\\/?]).{8,}$"
    );

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final PermissionCacheService permissionCacheService;

    private User findById(Long id) {
        return userRepository.findById(id);
    }

    private void validatePassword(String password) {
        if (password == null || !PASSWORD_PATTERN.matcher(password).matches()) {
            throw new IllegalArgumentException("密码强度不足：至少8位，需包含大写字母、小写字母、数字和特殊字符");
        }
    }

    public PageVO<User> page(PageDTO dto) {
        Page<User> page = new Page<>(dto.getCurrent(), dto.getSize());
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<>();
        if (dto.getKeyword() != null && !dto.getKeyword().isEmpty()) {
            wrapper.like(User::getUsername, dto.getKeyword())
                    .or()
                    .like(User::getName, dto.getKeyword());
        }
        wrapper.eq(User::getDeleteStatus, false);
        wrapper.orderByDesc(User::getCreateTime);
        Page<User> result = userRepository.selectPage(page, wrapper);
        return PageVO.of(result);
    }

    public List<User> list() {
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(User::getDeleteStatus, false);
        return userRepository.selectList(wrapper);
    }

    public User getById(Long id) {
        return userRepository.findById(id);
    }

    public User getCurrentProfile(Long userId) {
        User user = findById(userId);
        if (user == null) {
            throw new IllegalArgumentException("用户不存在");
        }
        return user;
    }

    @Transactional
    public User updateCurrentProfile(Long userId, ProfileUpdateDTO dto) {
        getCurrentProfile(userId);
        User update = new User();
        update.setId(userId);
        update.setName(dto.getName().trim());
        update.setSex(dto.getSex());
        update.setMobile(trimToNull(dto.getMobile()));
        update.setEmail(trimToNull(dto.getEmail()));
        userRepository.updateById(update);
        return getCurrentProfile(userId);
    }

    @Transactional
    public User updateCurrentAvatar(Long userId, String avatarUrl) {
        getCurrentProfile(userId);
        User update = new User();
        update.setId(userId);
        update.setAvatar(avatarUrl);
        userRepository.updateById(update);
        return getCurrentProfile(userId);
    }

    @Transactional
    public void add(User user) {
        User exist = userRepository.findByUsername(user.getUsername());
        if (exist != null) {
            throw new IllegalArgumentException("用户名已存在");
        }
        validatePassword(user.getPassword());
        user.setPassword(passwordEncoder.encode(user.getPassword()));
        user.setStatus(true);
        userRepository.insert(user);
    }

    @Transactional
    public void update(User user) {
        User exist = findById(user.getId());
        if (exist == null) {
            throw new IllegalArgumentException("用户不存在");
        }
        if (user.getPassword() == null || user.getPassword().isEmpty()) {
            user.setPassword(null);
        } else {
            validatePassword(user.getPassword());
            user.setPassword(passwordEncoder.encode(user.getPassword()));
        }
        userRepository.updateById(user);
    }

    @Transactional
    public void delete(Long id) {
        User user = findById(id);
        if (user == null) {
            throw new IllegalArgumentException("用户不存在");
        }
        user.setDeleteStatus(true);
        userRepository.deleteById(user);
        permissionCacheService.evictUserStatus(id);
    }

    @Transactional
    public void toggleStatus(Long id, Boolean status) {
        User user = findById(id);
        if (user == null) {
            throw new IllegalArgumentException("用户不存在");
        }
        user.setStatus(status);
        userRepository.updateById(user);
        permissionCacheService.evictUserStatus(id);
    }

    /**
     * 重置密码 — 需要验证旧密码
     */
    @Transactional
    public void resetPassword(Long id, String oldPassword, String newPassword) {
        User user = findById(id);
        if (user == null) {
            throw new IllegalArgumentException("用户不存在");
        }
        if (!passwordEncoder.matches(oldPassword, user.getPassword())
                && !SecureUtil.sha256(oldPassword).equals(user.getPassword())) {
            throw new IllegalArgumentException("旧密码错误");
        }
        if (oldPassword.equals(newPassword)) {
            throw new IllegalArgumentException("新密码不能与旧密码相同");
        }
        validatePassword(newPassword);
        user.setPassword(passwordEncoder.encode(newPassword));
        userRepository.updateById(user);
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
