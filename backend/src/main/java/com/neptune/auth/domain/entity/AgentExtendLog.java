package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 批量加时记录（支持撤销） */
@TableName("admin_extend_log")
public class AgentExtendLog {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String batchNo;
    private String scope;
    private String scopeValue;
    private String addMode;
    private Integer addDays;
    private BigDecimal addPercent;
    private String untilDate;
    private Integer affectedMachines;
    private Integer affectedCards;
    private String reason;
    private Long adminId;
    private String adminName;
    private Integer reversible;
    private Integer reverted;
    private LocalDateTime revertedAt;
    private LocalDateTime createTime;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getBatchNo() { return batchNo; }
    public void setBatchNo(String batchNo) { this.batchNo = batchNo; }
    public String getScope() { return scope; }
    public void setScope(String scope) { this.scope = scope; }
    public String getScopeValue() { return scopeValue; }
    public void setScopeValue(String scopeValue) { this.scopeValue = scopeValue; }
    public String getAddMode() { return addMode; }
    public void setAddMode(String addMode) { this.addMode = addMode; }
    public Integer getAddDays() { return addDays; }
    public void setAddDays(Integer addDays) { this.addDays = addDays; }
    public BigDecimal getAddPercent() { return addPercent; }
    public void setAddPercent(BigDecimal addPercent) { this.addPercent = addPercent; }
    public String getUntilDate() { return untilDate; }
    public void setUntilDate(String untilDate) { this.untilDate = untilDate; }
    public Integer getAffectedMachines() { return affectedMachines; }
    public void setAffectedMachines(Integer affectedMachines) { this.affectedMachines = affectedMachines; }
    public Integer getAffectedCards() { return affectedCards; }
    public void setAffectedCards(Integer affectedCards) { this.affectedCards = affectedCards; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public Long getAdminId() { return adminId; }
    public void setAdminId(Long adminId) { this.adminId = adminId; }
    public String getAdminName() { return adminName; }
    public void setAdminName(String adminName) { this.adminName = adminName; }
    public Integer getReversible() { return reversible; }
    public void setReversible(Integer reversible) { this.reversible = reversible; }
    public Integer getReverted() { return reverted; }
    public void setReverted(Integer reverted) { this.reverted = reverted; }
    public LocalDateTime getRevertedAt() { return revertedAt; }
    public void setRevertedAt(LocalDateTime revertedAt) { this.revertedAt = revertedAt; }
    public LocalDateTime getCreateTime() { return createTime; }
    public void setCreateTime(LocalDateTime createTime) { this.createTime = createTime; }
}
