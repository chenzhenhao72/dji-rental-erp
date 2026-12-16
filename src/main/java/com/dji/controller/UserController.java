package com.dji.controller;

import com.dji.common.PageDTO;
import com.dji.common.PageVO;
import com.dji.common.RequiresPermission;
import com.dji.common.Auditable;
import com.dji.common.dto.ProfilePasswordDTO;
import com.dji.common.dto.ProfileUpdateDTO;
import com.dji.common.dto.ResetPasswordDTO;
import com.dji.common.Result;
import com.dji.common.dto.UserDTO;
import com.dji.common.vo.ProfileVO;
import com.dji.entity.Role;
import com.dji.entity.User;
import com.dji.repository.UserRepository;
import com.dji.security.AuthCookieService;
import com.dji.security.LoginUser;
import com.dji.security.SecurityUtils;
import com.dji.service.AuthService;
import com.dji.storage.StorageService;
import com.dji.service.UserRoleService;
import com.dji.service.UserService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import javax.servlet.http.HttpServletResponse;
import javax.validation.Valid;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.Locale;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Api(tags = "用户管理")
@RestController
@RequestMapping("/api/user")
@RequiredArgsConstructor
@Validated
public class UserController {

    private final UserService userService;
    private final UserRoleService userRoleService;
    private final UserRepository userRepository;
    private final StorageService storageService;
    private final AuthService authService;
    private final AuthCookieService authCookieService;

    private static final long MAX_AVATAR_SIZE = 2L * 1024 * 1024;

    @ApiOperation("分页查询用户")
    @GetMapping("/page")
    @RequiresPermission("user:list")
    public Result<PageVO<User>> page(PageDTO dto) {
        return Result.ok(userService.page(dto));
    }

    @ApiOperation("查询所有用户")
    @GetMapping("/list")
    @RequiresPermission("user:list")
    public Result<List<User>> list() {
        return Result.ok(userService.list());
    }

    @ApiOperation("获取个人资料")
    @GetMapping("/profile")
    public Result<ProfileVO> profile() {
        return Result.ok(toProfileVO(userService.getCurrentProfile(requireCurrentUserId())));
    }

    @ApiOperation("修改个人资料")
    @PutMapping("/profile")
    @Auditable(module = "个人中心", action = "修改个人资料", target = "'当前用户'", detail = "'fields:name,sex,mobile,email'")
    public Result<ProfileVO> updateProfile(@Valid @RequestBody ProfileUpdateDTO dto) {
        User user = userService.updateCurrentProfile(requireCurrentUserId(), dto);
        LoginUser loginUser = SecurityUtils.getCurrentUser();
        if (loginUser != null) {
            loginUser.setName(user.getName());
        }
        return Result.ok(toProfileVO(user));
    }

    @ApiOperation("修改个人头像")
    @PostMapping("/profile/avatar")
    @Auditable(module = "个人中心", action = "修改头像", target = "'当前用户'", detail = "'avatar updated'")
    public Result<ProfileVO> updateAvatar(@RequestPart("file") MultipartFile file) throws IOException {
        validateAvatar(file);
        String uploadedUrl = storageService.upload(file);
        try {
            User user = userService.updateCurrentAvatar(requireCurrentUserId(), uploadedUrl);
            return Result.ok(toProfileVO(user));
        } catch (RuntimeException e) {
            try {
                storageService.delete(uploadedUrl);
            } catch (Exception ignored) {
                // 数据库更新失败时尽力清理本次新上传文件，不覆盖原始异常。
            }
            throw e;
        }
    }

    @ApiOperation("修改个人密码")
    @PutMapping("/profile/password")
    @Auditable(module = "个人中心", action = "修改密码", target = "'当前用户'", detail = "'redacted'")
    public Result<Void> updateProfilePassword(@Valid @RequestBody ProfilePasswordDTO dto,
                                              HttpServletResponse response) {
        Long userId = requireCurrentUserId();
        userService.resetPassword(userId, dto.getOldPassword(), dto.getNewPassword());
        authService.logout(SecurityUtils.getCurrentUser());
        authCookieService.clear(response);
        return Result.ok();
    }

    @ApiOperation("根据ID查询用户")
    @GetMapping("/{id}")
    @RequiresPermission("user:query")
    public Result<User> getById(@PathVariable Long id) {
        return Result.ok(userService.getById(id));
    }

    @ApiOperation("新增用户")
    @PostMapping
    @RequiresPermission("user:create")
    public Result<Void> add(@Validated(UserDTO.AddValidator.class) @RequestBody UserDTO dto) {
        User user = new User();
        user.setUsername(dto.getUsername());
        user.setPassword(dto.getPassword());
        user.setName(dto.getName());
        user.setSex(dto.getSex());
        user.setMobile(dto.getMobile());
        user.setEmail(dto.getEmail());
        user.setAvatar(dto.getAvatar());
        userService.add(user);
        return Result.ok();
    }

    @ApiOperation("修改用户")
    @PutMapping
    @RequiresPermission("user:update")
    public Result<Void> update(@RequestBody UserDTO dto) {
        User user = new User();
        user.setId(dto.getId());
        user.setUsername(dto.getUsername());
        user.setPassword(dto.getPassword());
        user.setName(dto.getName());
        user.setSex(dto.getSex());
        user.setMobile(dto.getMobile());
        user.setEmail(dto.getEmail());
        user.setAvatar(dto.getAvatar());
        user.setStatus(dto.getStatus());
        userService.update(user);
        return Result.ok();
    }

    @ApiOperation("删除用户")
    @DeleteMapping("/{id}")
    @RequiresPermission("user:delete")
    public Result<Void> delete(@PathVariable Long id) {
        userService.delete(id);
        return Result.ok();
    }

    @ApiOperation("启用/禁用用户")
    @PutMapping("/status/{id}")
    @RequiresPermission("user:update")
    public Result<Void> toggleStatus(@PathVariable Long id, @RequestParam Boolean status) {
        userService.toggleStatus(id, status);
        return Result.ok();
    }

    @ApiOperation("重置密码")
    @PutMapping("/password/{id}")
    @RequiresPermission("user:update")
    public Result<Void> resetPassword(@PathVariable Long id, @Valid @RequestBody ResetPasswordDTO dto) {
        userService.resetPassword(id, dto.getOldPassword(), dto.getNewPassword());
        return Result.ok();
    }

    @ApiOperation("获取用户的角色ID列表")
    @GetMapping("/{id}/roles")
    @RequiresPermission("user:query")
    public Result<Set<Long>> getRoles(@PathVariable Long id) {
        return Result.ok(userRoleService.getRoleIdsByUserId(id));
    }

    @ApiOperation("为用户分配角色")
    @PutMapping("/{id}/roles")
    @RequiresPermission("user:assignRoles")
    public Result<Void> assignRoles(@PathVariable Long id, @RequestBody List<Long> roleIds) {
        userRoleService.assignRoles(id, roleIds);
        return Result.ok();
    }

    @ApiOperation("获取当前用户权限")
    @GetMapping("/permissions")
    public Result<Set<String>> getPermissions() {
        Set<String> perms = SecurityUtils.getCurrentPermissions();
        return Result.ok(perms != null ? perms : Collections.emptySet());
    }

    @ApiOperation("获取用户简单列表（按分类）")
    @GetMapping("/simple-list")
    public Result<List<User>> simpleList(@RequestParam(defaultValue = "active") String type) {
        List<User> list;
        if ("deleted".equals(type)) {
            list = userRepository.listDeletedUsers();
        } else {
            list = userRepository.listActiveUsers();
        }
        return Result.ok(list);
    }

    private Long requireCurrentUserId() {
        Long userId = SecurityUtils.getCurrentUserId();
        if (userId == null) {
            throw new IllegalArgumentException("当前用户信息不存在");
        }
        return userId;
    }

    private ProfileVO toProfileVO(User user) {
        ProfileVO vo = new ProfileVO();
        vo.setId(user.getId());
        vo.setUsername(user.getUsername());
        vo.setName(user.getName());
        vo.setSex(user.getSex());
        vo.setMobile(user.getMobile());
        vo.setEmail(user.getEmail());
        vo.setAvatar(user.getAvatar());
        vo.setCreateTime(user.getCreateTime());
        vo.setRoleNames(SecurityUtils.getCurrentRoles().stream()
                .map(Role::getName)
                .filter(name -> name != null && !name.trim().isEmpty())
                .distinct()
                .collect(Collectors.toList()));
        return vo;
    }

    private void validateAvatar(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("请选择头像文件");
        }
        if (file.getSize() > MAX_AVATAR_SIZE) {
            throw new IllegalArgumentException("头像大小不能超过2MB");
        }
        String contentType = file.getContentType();
        String filename = file.getOriginalFilename() == null
                ? "" : file.getOriginalFilename().toLowerCase(Locale.ROOT);
        boolean extensionAllowed = filename.endsWith(".jpg") || filename.endsWith(".jpeg")
                || filename.endsWith(".png") || filename.endsWith(".webp");
        if (!extensionAllowed || !("image/jpeg".equals(contentType)
                || "image/png".equals(contentType) || "image/webp".equals(contentType))) {
            throw new IllegalArgumentException("头像仅支持 JPG、PNG 或 WebP 格式");
        }

        byte[] header = new byte[12];
        int read;
        try (InputStream input = file.getInputStream()) {
            read = input.read(header);
        }
        boolean signatureMatches = "image/jpeg".equals(contentType) && read >= 3
                && (header[0] & 0xff) == 0xff && (header[1] & 0xff) == 0xd8 && (header[2] & 0xff) == 0xff;
        signatureMatches = signatureMatches || ("image/png".equals(contentType) && read >= 8
                && (header[0] & 0xff) == 0x89 && header[1] == 0x50 && header[2] == 0x4e && header[3] == 0x47
                && header[4] == 0x0d && header[5] == 0x0a && header[6] == 0x1a && header[7] == 0x0a);
        signatureMatches = signatureMatches || ("image/webp".equals(contentType) && read >= 12
                && header[0] == 'R' && header[1] == 'I' && header[2] == 'F' && header[3] == 'F'
                && header[8] == 'W' && header[9] == 'E' && header[10] == 'B' && header[11] == 'P');
        if (!signatureMatches) {
            throw new IllegalArgumentException("头像文件内容与格式不匹配");
        }
    }
}
