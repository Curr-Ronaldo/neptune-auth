package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/** 客户端证书 pin 上报（用于证书轮换灰度：谁已经带上新 pin 集合） */
@TableName("client_pin_report")
public class ClientPinReport {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    /** 客户端内置 pin 集合的摘要（轮换灰度依据） */
    private String pinSetHash;
    /** 本次握手实际看到的证书 SPKI 摘要 */
    private String certSpki;
    /** ok / unpinned / chain_fail */
    private String result;
    private String ip;
    private LocalDateTime createTime;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getPinSetHash() { return pinSetHash; }
    public void setPinSetHash(String pinSetHash) { this.pinSetHash = pinSetHash; }
    public String getCertSpki() { return certSpki; }
    public void setCertSpki(String certSpki) { this.certSpki = certSpki; }
    public String getResult() { return result; }
    public void setResult(String result) { this.result = result; }
    public String getIp() { return ip; }
    public void setIp(String ip) { this.ip = ip; }
    public LocalDateTime getCreateTime() { return createTime; }
    public void setCreateTime(LocalDateTime createTime) { this.createTime = createTime; }
}
