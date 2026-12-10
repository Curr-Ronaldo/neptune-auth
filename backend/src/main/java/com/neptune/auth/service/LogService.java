package com.neptune.auth.service;

import com.neptune.auth.domain.entity.AgentLog;
import com.neptune.auth.mapper.AgentLogMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 操作日志写入。
 */
@Service
public class LogService {

    private static final DateTimeFormatter TRACE_FMT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss", Locale.ROOT);

    private final AgentLogMapper logMapper;

    public LogService(AgentLogMapper logMapper) {
        this.logMapper = logMapper;
    }

    public void write(String category, String action, String level, String message,
                      String operator, String sourceIp) {
        AgentLog log = new AgentLog();
        log.setTraceId(LocalDateTime.now().format(TRACE_FMT) + "_"
                + Long.toHexString(ThreadLocalRandom.current().nextLong()));
        log.setCategory(category);
        log.setAction(action);
        log.setLevel(level);
        log.setMessage(message != null && message.length() > 500 ? message.substring(0, 500) : message);
        log.setOperator(operator == null ? "" : operator);
        log.setSourceIp(sourceIp == null ? "" : sourceIp);
        logMapper.insert(log);
    }
}
