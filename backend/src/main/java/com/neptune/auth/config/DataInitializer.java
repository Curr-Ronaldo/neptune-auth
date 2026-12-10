package com.neptune.auth.config;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.domain.entity.Admin;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.mapper.AdminMapper;
import com.neptune.auth.mapper.AgentMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ApplicationArguments;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * 启动初始化：
 * 1. 修正初始代理商的密码哈希；
 * 2. 确保存在作者端账号 admin / admin123（与代理端初始账号一致）。
 */
@Configuration
public class DataInitializer {

    private static final Logger log = LoggerFactory.getLogger(DataInitializer.class);
    private static final String DEFAULT_PASSWORD = "admin123";

    private static final String ADMIN_USERNAME = "admin";
    private static final String ADMIN_PASSWORD = "admin123";

    @Bean
    public ApplicationRunner initAgentPassword(AgentMapper agentMapper) {
        return (ApplicationArguments args) -> {
            BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
            Agent admin = agentMapper.selectOne(
                    new LambdaQueryWrapper<Agent>().eq(Agent::getUsername, "admin"));
            if (admin == null) {
                return;
            }
            String pwd = admin.getPassword();
            boolean looksLikeBcrypt = pwd != null
                    && pwd.length() == 60
                    && (pwd.startsWith("$2a$") || pwd.startsWith("$2b$") || pwd.startsWith("$2y$"));
            if (looksLikeBcrypt) {
                // 校验真伪：占位串虽然格式对但校验不过
                try {
                    if (encoder.matches(DEFAULT_PASSWORD, pwd)) {
                        log.info("初始代理商 admin 密码已就绪");
                        return;
                    }
                } catch (IllegalArgumentException ignored) {
                    // 哈希格式非法，落到下面重编码
                }
            }
            admin.setPassword(encoder.encode(DEFAULT_PASSWORD));
            agentMapper.updateById(admin);
            log.warn("已重置初始代理商 admin 的密码为默认值 {}，请登录后立即修改", DEFAULT_PASSWORD);
        };
    }

    /** 首次启动创建超管账号 */
    @Bean
    public ApplicationRunner initSuperAdmin(AdminMapper adminMapper) {
        return (ApplicationArguments args) -> {
            Long count = adminMapper.selectCount(new LambdaQueryWrapper<Admin>());
            if (count != null && count > 0) {
                return;
            }
            BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
            Admin a = new Admin();
            a.setUsername(ADMIN_USERNAME);
            a.setPassword(encoder.encode(ADMIN_PASSWORD));
            a.setRole("superadmin");
            a.setEnabled(1);
            a.setDeleted(0);
            adminMapper.insert(a);
            log.warn("已创建超管账号 {} / {}，请登录后立即修改密码", ADMIN_USERNAME, ADMIN_PASSWORD);
        };
    }
}
