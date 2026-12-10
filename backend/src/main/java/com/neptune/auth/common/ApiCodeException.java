package com.neptune.auth.common;

/**
 * 带错误码的业务异常。
 *
 * 单独一个类而不是改 BusinessException：现有 20+ 处调用不想动，改动面越小越安全。
 */
public class ApiCodeException extends BusinessException {

    private final String code;

    public ApiCodeException(String code, String message, int status) {
        super(message, status);
        this.code = code;
    }

    public ApiCodeException(String code, String message) {
        this(code, message, 401);
    }

    public String getCode() {
        return code;
    }
}
