package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 客户端环境检测上报记录（封禁证据）。
 *
 * items 是客户端上传的完整证据 JSON 串：[{kind,name,path,detail},...]；
 * deleted 是自动删除回执 JSON 串：[{path,ok,reason},...]；
 * 有命中（hitCount>0）或删除回执时才插行；空 items 心跳只更新 client_session.env_report_at。
 */
@TableName("client_env_report")
public class ClientEnvReport {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String sessionId;
    private String username;
    private String hwid;
    private String ip;
    private String items;
    /** items 的 sha256（服务端算），10 分钟内同 user+hwid+items_sha 去重 */
    private String itemsSha;
    private Integer hitCount;
    /** 被规则级白名单豁免掉的命中项数量（不计入封禁，但仍留证） */
    private Integer exemptHits;
    private Integer banned;
    private Integer whitelisted;
    private Integer proofOk;
    private String selfSha256;
    /** 自动删除回执 JSON 数组（列名 delete_receipt，避免与 MyBatis-Plus 逻辑删除字段 deleted 冲突） */
    private String deleteReceipt;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getHwid() { return hwid; }
    public void setHwid(String hwid) { this.hwid = hwid; }
    public String getIp() { return ip; }
    public void setIp(String ip) { this.ip = ip; }
    public String getItems() { return items; }
    public void setItems(String items) { this.items = items; }
    public String getItemsSha() { return itemsSha; }
    public void setItemsSha(String itemsSha) { this.itemsSha = itemsSha; }
    public Integer getHitCount() { return hitCount; }
    public void setHitCount(Integer hitCount) { this.hitCount = hitCount; }
    public Integer getExemptHits() { return exemptHits; }
    public void setExemptHits(Integer exemptHits) { this.exemptHits = exemptHits; }
    public Integer getBanned() { return banned; }
    public void setBanned(Integer banned) { this.banned = banned; }
    public Integer getWhitelisted() { return whitelisted; }
    public void setWhitelisted(Integer whitelisted) { this.whitelisted = whitelisted; }
    public Integer getProofOk() { return proofOk; }
    public void setProofOk(Integer proofOk) { this.proofOk = proofOk; }
    public String getSelfSha256() { return selfSha256; }
    public void setSelfSha256(String selfSha256) { this.selfSha256 = selfSha256; }
    public String getDeleteReceipt() { return deleteReceipt; }
    public void setDeleteReceipt(String deleteReceipt) { this.deleteReceipt = deleteReceipt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
