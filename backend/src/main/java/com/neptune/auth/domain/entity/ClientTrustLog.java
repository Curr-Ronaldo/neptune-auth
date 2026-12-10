package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/** 客户端信任分上报（分散校验的结果，用于服务端按分下发功能开关） */
@TableName("client_trust_log")
public class ClientTrustLog {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String sessionId;
    /** 0~100 */
    private Integer score;
    /** 缺失项 JSON 数组，如 ["resp_sig","pin"] */
    private String missing;
    /** 明细 JSON，如 {"pin":true,"code_hash":false} */
    private String items;
    private String ip;
    private LocalDateTime createTime;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }
    public Integer getScore() { return score; }
    public void setScore(Integer score) { this.score = score; }
    public String getMissing() { return missing; }
    public void setMissing(String missing) { this.missing = missing; }
    public String getItems() { return items; }
    public void setItems(String items) { this.items = items; }
    public String getIp() { return ip; }
    public void setIp(String ip) { this.ip = ip; }
    public LocalDateTime getCreateTime() { return createTime; }
    public void setCreateTime(LocalDateTime createTime) { this.createTime = createTime; }
}
