package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/** 客户端会话 */
@TableName("client_session")
public class ClientSession {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String sessionId;
    private Long userId;
    private String username;
    private String hwid;
    /** 登录时绑定的设备 Ed25519 公钥（base64，32 字节裸公钥）；null = 旧会话 */
    private String devicePubkey;
    private String ip;
    private String userAgent;
    private Long cardId;
    private LocalDateTime expireAt;
    private LocalDateTime lastSeen;
    private Integer kicked;
    private String kickReason;
    /** 最近一次环境检测上报时间（空 items 心跳也会刷新；缺报检测用） */
    private LocalDateTime envReportAt;
    private LocalDateTime createTime;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getHwid() { return hwid; }
    public void setHwid(String hwid) { this.hwid = hwid; }
    public String getDevicePubkey() { return devicePubkey; }
    public void setDevicePubkey(String devicePubkey) { this.devicePubkey = devicePubkey; }
    public String getIp() { return ip; }
    public void setIp(String ip) { this.ip = ip; }
    public String getUserAgent() { return userAgent; }
    public void setUserAgent(String userAgent) { this.userAgent = userAgent; }
    public Long getCardId() { return cardId; }
    public void setCardId(Long cardId) { this.cardId = cardId; }
    public LocalDateTime getExpireAt() { return expireAt; }
    public void setExpireAt(LocalDateTime expireAt) { this.expireAt = expireAt; }
    public LocalDateTime getLastSeen() { return lastSeen; }
    public void setLastSeen(LocalDateTime lastSeen) { this.lastSeen = lastSeen; }
    public Integer getKicked() { return kicked; }
    public void setKicked(Integer kicked) { this.kicked = kicked; }
    public String getKickReason() { return kickReason; }
    public void setKickReason(String kickReason) { this.kickReason = kickReason; }
    public LocalDateTime getEnvReportAt() { return envReportAt; }
    public void setEnvReportAt(LocalDateTime envReportAt) { this.envReportAt = envReportAt; }
    public LocalDateTime getCreateTime() { return createTime; }
    public void setCreateTime(LocalDateTime createTime) { this.createTime = createTime; }
}