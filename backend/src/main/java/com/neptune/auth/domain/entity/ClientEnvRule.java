package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 客户端环境检测规则（高危软件清单，后台在线增删改）。
 *
 * match_type:
 *   exe_name           正在运行的进程可执行文件名（全等，忽略大小写）
 *   name_keyword       注册表卸载项 DisplayName 包含关键字（已安装软件）
 *   service_name       系统服务名（HKLM\SYSTEM\CurrentControlSet\Services 子键名）
 *   debugger_attached  自身被调试（客户端内置检测项）
 *
 * auto_delete 保留兼容字段（已不再使用）：命中后的自删除由客户端内置高危集合自行完成，
 * 服务端只按上报证据封号。
 */
@TableName("client_env_rule")
public class ClientEnvRule {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String matchType;
    private String pattern;
    private String label;
    private Integer enabled;
    private Integer autoDelete;
    private String note;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getMatchType() { return matchType; }
    public void setMatchType(String matchType) { this.matchType = matchType; }
    public String getPattern() { return pattern; }
    public void setPattern(String pattern) { this.pattern = pattern; }
    public String getLabel() { return label; }
    public void setLabel(String label) { this.label = label; }
    public Integer getEnabled() { return enabled; }
    public void setEnabled(Integer enabled) { this.enabled = enabled; }
    public Integer getAutoDelete() { return autoDelete; }
    public void setAutoDelete(Integer autoDelete) { this.autoDelete = autoDelete; }
    public String getNote() { return note; }
    public void setNote(String note) { this.note = note; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
