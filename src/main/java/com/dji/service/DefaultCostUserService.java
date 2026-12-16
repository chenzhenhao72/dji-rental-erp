package com.dji.service;

import com.dji.entity.User;
import com.dji.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Service;

/**
 * 默认成本归属用户的单一解析入口，并在启动时 fail-fast 校验部署前置条件。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DefaultCostUserService implements ApplicationRunner {

    private final UserRepository userRepository;

    @Value("${order.default-cost-username:admin}")
    private String defaultUsername;

    public User requireActiveDefaultUser() {
        String username = defaultUsername != null ? defaultUsername.trim() : "";
        if (username.isEmpty()) {
            throw new IllegalStateException("未配置 order.default-cost-username");
        }
        User user = userRepository.findByUsername(username);
        if (user == null || user.getId() == null) {
            throw new IllegalStateException("默认成本用户不存在: " + username
                    + "；请先创建该用户或设置 ORDER_DEFAULT_COST_USERNAME");
        }
        if (!Boolean.TRUE.equals(user.getStatus())) {
            throw new IllegalStateException("默认成本用户未启用: " + username);
        }
        return user;
    }

    public Long requireActiveDefaultUserId() {
        return requireActiveDefaultUser().getId();
    }

    @Override
    public void run(ApplicationArguments args) {
        User user = requireActiveDefaultUser();
        log.info("默认成本用户启动校验通过 username={}, id={}", user.getUsername(), user.getId());
    }
}
