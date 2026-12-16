package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 客户端运行库完整性策略（每个 DLL 一行，后台可在线改）。
 *
 * mode=report  只上报，不阻断；
 * mode=enforce 且 allow_unknown=0 时，客户端遇到不在 hashes 里的文件拒绝加载。
 * leechcore.dll 默认 allow_unknown=1：用户换 leechcore 版本兼容其它 DMA 硬件，只上报不拦。
 */
@TableName("client_integrity_policy")
public class ClientIntegrityPolicy {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String fileName;
    /** report | enforce */
    private String mode;
    /** 1 = 哈希不在白名单也放行（仅上报） */
    private Integer allowUnknown;
    /** 允许的 sha256，小写 hex，逗号分隔 */
    private String hashes;
    private String note;
    private Integer enabled;
    private String updatedBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }
    public String getMode() { return mode; }
    public void setMode(String mode) { this.mode = mode; }
    public Integer getAllowUnknown() { return allowUnknown; }
    public void setAllowUnknown(Integer allowUnknown) { this.allowUnknown = allowUnknown; }
    public String getHashes() { return hashes; }
    public void setHashes(String hashes) { this.hashes = hashes; }
    public String getNote() { return note; }
    public void setNote(String note) { this.note = note; }
    public Integer getEnabled() { return enabled; }
    public void setEnabled(Integer enabled) { this.enabled = enabled; }
    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String updatedBy) { this.updatedBy = updatedBy; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
