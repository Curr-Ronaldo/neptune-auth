package com.neptune.auth.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 全局异常处理：所有错误统一返回 {"error":"中文消息"}，与 Vento Hub 的响应格式一致。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private static Map<String, Object> body(String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("error", message);
        return m;
    }

    /** 带错误码：客户端按 code 分支，不去匹配中文文案 */
    private static Map<String, Object> body(String message, String code) {
        Map<String, Object> m = body(message);
        if (code != null && !code.isBlank()) {
            m.put("code", code);
        }
        return m;
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Map<String, Object>> handleBusiness(BusinessException ex) {
        String code = ex instanceof ApiCodeException ac ? ac.getCode() : null;
        return ResponseEntity.status(ex.getStatus()).body(body(ex.getMessage(), code));
    }

    /** 方法不支持（例：POST /api/v1/client/version）→ 405，不再被兜底 handler 吞成 500 */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> handleMethod(HttpRequestMethodNotSupportedException ex) {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .body(body("该接口不支持 " + ex.getMethod() + " 方法", "method_not_allowed"));
    }

    /** 客户端强制退出：多带 force_exit / reason，客户端据此调用 std::_Exit */
    @ExceptionHandler(ClientExitException.class)
    public ResponseEntity<Map<String, Object>> handleExit(ClientExitException ex) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("error", ex.getMessage());
        m.put("force_exit", true);
        m.put("reason", ex.getReason());
        // 客户端按 code 选文案（expired / banned / kicked / gone …）
        m.put("code", ex.getReason());
        return ResponseEntity.status(ex.getStatus()).body(m);
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, BindException.class})
    public ResponseEntity<Map<String, Object>> handleValidation(Exception ex) {
        String msg = "参数校验失败";
        if (ex instanceof MethodArgumentNotValidException manve && manve.getBindingResult().getFieldError() != null) {
            msg = manve.getBindingResult().getFieldError().getDefaultMessage();
        } else if (ex instanceof BindException be && be.getBindingResult().getFieldError() != null) {
            msg = be.getBindingResult().getFieldError().getDefaultMessage();
        }
        return ResponseEntity.badRequest().body(body(msg));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleOther(Exception ex) {
        log.error("未捕获异常", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(body("服务内部错误：" + ex.getMessage()));
    }
}
