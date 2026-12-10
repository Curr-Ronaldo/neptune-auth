package com.neptune.auth.common;

/**
 * 业务异常：抛出后由 {@link GlobalExceptionHandler} 统一转成 {"error":"消息"}。
 */
public class BusinessException extends RuntimeException {

    private final int status;

    public BusinessException(String message) {
        this(message, 400);
    }

    public BusinessException(String message, int status) {
        super(message);
        this.status = status;
    }

    public int getStatus() {
        return status;
    }
}
