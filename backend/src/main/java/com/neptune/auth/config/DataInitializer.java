package com.neptune.auth.config;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.domain.entity.Admin;
import com.neptune.auth.mapper.AdminMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ApplicationArguments;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * 启动初始化：首次启动时确保存在超级管理员账号。
 */
@Configuration
public class DataInitializer {

    private static final Logger log = LoggerFactory.getLogger(DataInitializer.class);
    private static final String ADMIN_USERNAME = "admin";
    private static final String ADMIN_PASSWORD = "admin123";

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
