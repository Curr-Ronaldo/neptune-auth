package com.neptune.auth.common;

/**
 * 客户端「强制退出」语义：服务器要求客户端停止使用（到期 / 被封 / 停服 / 被踢）。
 *
 * 与 {@link BusinessException} 的区别：这个除了 400/401/403 文案，还会多带
 * {@code force_exit=true} 和 {@code reason}，客户端拿到后应直接退出进程，
 * 而不是留在登录界面让用户重试。
 */
public class ClientExitException extends RuntimeException {

    private final int status;
    private final String reason;

    public ClientExitException(String message, String reason) {
        this(message, reason, 401);
    }

    public ClientExitException(String message, String reason, int status) {
        super(message);
        this.reason = reason;
        this.status = status;
    }

    public int getStatus() {
        return status;
    }

    public String getReason() {
        return reason;
    }
}
