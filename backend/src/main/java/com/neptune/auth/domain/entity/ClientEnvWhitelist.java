package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 环境检测白名单（按 hwid，可细化到单条规则）。
 *
 * ruleType / rulePattern 为空串 = 整机豁免：该机器不扫描、不封、不自删（旧行为）。
 * ruleType + rulePattern 非空 = 规则级豁免：只放过这一条高危规则，
 * 命中其它规则仍然照常封号（exe_name / service_name / name_keyword / debugger_attached）。
 */
@TableName("client_env_whitelist")
public class ClientEnvWhitelist {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String hwid;
    /** 关联的规则 id（规则被改被删后仍按 ruleType+rulePattern 生效） */
    private Long ruleId;
    /** 规则类型快照；空串 = 整机豁免 */
    private String ruleType;
    /** 规则匹配值快照；空串 = 整机豁免 */
    private String rulePattern;
    private String note;
    private String createdBy;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getHwid() { return hwid; }
    public void setHwid(String hwid) { this.hwid = hwid; }
    public Long getRuleId() { return ruleId; }
    public void setRuleId(Long ruleId) { this.ruleId = ruleId; }
    public String getRuleType() { return ruleType; }
    public void setRuleType(String ruleType) { this.ruleType = ruleType; }
    public String getRulePattern() { return rulePattern; }
    public void setRulePattern(String rulePattern) { this.rulePattern = rulePattern; }
    public String getNote() { return note; }
    public void setNote(String note) { this.note = note; }
    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String createdBy) { this.createdBy = createdBy; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
