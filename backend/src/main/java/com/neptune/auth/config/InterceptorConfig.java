package com.neptune.auth.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 注册认证拦截器。
 *
 * - 代理侧：/api/v1/**（排除 /api/v1/admin/**，管理员路径不接受代理令牌）
 * - 管理侧：/api/v1/admin/**
 *
 * 两套令牌用不同密钥签发，互不通用。
 */
@Configuration
public class InterceptorConfig implements WebMvcConfigurer {

    private final AuthInterceptor authInterceptor;
    private final AdminAuthInterceptor adminAuthInterceptor;

    public InterceptorConfig(AuthInterceptor authInterceptor,
                             AdminAuthInterceptor adminAuthInterceptor) {
        this.authInterceptor = authInterceptor;
        this.adminAuthInterceptor = adminAuthInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // 代理侧：登录与客户端接口在 AuthInterceptor 内部放行
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/api/v1/**")
                .excludePathPatterns("/api/v1/admin/**")
                .excludePathPatterns("/api/v1/security/**");

        // 管理侧：登录接口在 AdminAuthInterceptor 内部放行
        registry.addInterceptor(adminAuthInterceptor)
                .addPathPatterns("/api/v1/admin/**");
    }
}
