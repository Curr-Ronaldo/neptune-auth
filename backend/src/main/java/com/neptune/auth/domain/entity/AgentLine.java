package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 总代理价格线：每个总代理可以定义自己这条线的平台基准单价。
 * 约束：baseUnitPrice >= 平台基准价（最多只能相等，不能更低）。
 */
@TableName("agent_line")
public class AgentLine {

    @TableId(type = IdType.INPUT)
    private Long rootAgentId;
    private BigDecimal baseUnitPrice;
    private String updateBy;
    private LocalDateTime updateTime;

    public Long getRootAgentId() { return rootAgentId; }
    public void setRootAgentId(Long rootAgentId) { this.rootAgentId = rootAgentId; }
    public BigDecimal getBaseUnitPrice() { return baseUnitPrice; }
    public void setBaseUnitPrice(BigDecimal baseUnitPrice) { this.baseUnitPrice = baseUnitPrice; }
    public String getUpdateBy() { return updateBy; }
    public void setUpdateBy(String updateBy) { this.updateBy = updateBy; }
    public LocalDateTime getUpdateTime() { return updateTime; }
    public void setUpdateTime(LocalDateTime updateTime) { this.updateTime = updateTime; }
}