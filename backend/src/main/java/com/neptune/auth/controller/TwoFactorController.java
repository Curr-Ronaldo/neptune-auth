package com.neptune.auth.controller;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.service.TwoFactorService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 2FA 绑定 / 校验接口（登录流程中用 setup_token，不走正式令牌）。
 *
 * <p>调用方无需登录：setup_token 本身就是 5~10 分钟的受限凭证。后续接入拦截器
 * 后可进一步限制 setup_token 只能访问本组接口。</p>
 */
@RestController
@RequestMapping("/api/v1/security/2fa")
public class TwoFactorController {

    private final TwoFactorService twoFactor;

    public TwoFactorController(TwoFactorService twoFactor) {
        this.twoFactor = twoFactor;
    }

    /** 用 setup_token 提交 6 位码，完成绑定并返回恢复码 */
    @PostMapping("/enable")
    public Map<String, Object> enable(@RequestBody Map<String, Object> body) {
        String setupToken = String.valueOf(body.getOrDefault("setup_token", ""));
        String code = String.valueOf(body.getOrDefault("code", ""));
        return twoFactor.confirmSetup(setupToken, code);
    }

    /** 查询 setup_token 是否有效（前端可用来提示） */
    @PostMapping("/verify")
    public Map<String, Object> verify(@RequestBody Map<String, Object> body) {
        String challengeId = String.valueOf(body.getOrDefault("challenge_id", ""));
        String code = body.get("code") == null ? null : String.valueOf(body.get("code"));
        String recovery = body.get("recovery_code") == null ? null : String.valueOf(body.get("recovery_code"));
        TwoFactorService.Challenge c = twoFactor.verifyChallenge(challengeId, code, recovery);
        if (c == null) {
            throw new BusinessException("验证码错误或已过期", 401);
        }
        return Map.of("ok", true, "account_type", c.accountType, "account_id", c.accountId);
    }
}
