package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 代理权限项（一条 = 一个被授予的操作 key，如 cards:view / generate:create）。
 *
 * 约定：某代理没有任何行 = 未配置 → 默认全部允许（兼容存量代理）。
 * 保存空集合时会写一条哨兵行 __none__，表示"显式无权限"。
 */
@TableName("agent_permission")
public class AgentPermission {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long agentId;
    private String permKey;
    private String createBy;
    private LocalDateTime createTime;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getAgentId() { return agentId; }
    public void setAgentId(Long agentId) { this.agentId = agentId; }
    public String getPermKey() { return permKey; }
    public void setPermKey(String permKey) { this.permKey = permKey; }
    public String getCreateBy() { return createBy; }
    public void setCreateBy(String createBy) { this.createBy = createBy; }
    public LocalDateTime getCreateTime() { return createTime; }
    public void setCreateTime(LocalDateTime createTime) { this.createTime = createTime; }
}
