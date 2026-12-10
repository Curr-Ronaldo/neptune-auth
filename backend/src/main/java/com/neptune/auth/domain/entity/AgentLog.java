package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 操作日志
 */
@TableName("agent_log")
public class AgentLog {

    @TableId(type = IdType.AUTO)
    private Long id;
    /** 链路追踪 ID */
    private String traceId;
    /** 日志分类：agent / client */
    private String category;
    /** 动作：login / logout / generate / redeem 等 */
    private String action;
    /** 级别：info / warn / error */
    private String level;
    /** 日志内容 */
    private String message;
    /** 操作者标识 */
    private String operator;
    /** 来源 IP */
    private String sourceIp;
    /** 创建时间 */
    private LocalDateTime createTime;


    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getLevel() { return level; }
    public void setLevel(String level) { this.level = level; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
    public String getOperator() { return operator; }
    public void setOperator(String operator) { this.operator = operator; }
    public String getSourceIp() { return sourceIp; }
    public void setSourceIp(String sourceIp) { this.sourceIp = sourceIp; }
    public LocalDateTime getCreateTime() { return createTime; }
    public void setCreateTime(LocalDateTime createTime) { this.createTime = createTime; }
}
