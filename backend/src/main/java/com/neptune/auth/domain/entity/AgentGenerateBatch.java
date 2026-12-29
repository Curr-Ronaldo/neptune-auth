package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 生成批次
 */
@TableName("agent_generate_batch")
public class AgentGenerateBatch {

    @TableId(type = IdType.AUTO)
    private Long id;
    /** 批次号 */
    private String batchId;
    /** 代理商 ID */
    private Long agentId;
    /** 卡密类型 ID */
    private Long cardTypeId;
    /** 快照：类型名称 */
    private String typeName;
    /** 本批张数 */
    private Integer cards;
    /** 每张卡密的天数 */
    private Integer daysEach;
    /** 每张卡密的额外小时数 */
    private Integer hoursEach;
    /** 快照：单价（元/小时） */
    private BigDecimal unitPrice;
    /** 本批总扣款（元） */
    private BigDecimal amount;

    /** 批次备注（代理自填，仅自己可见） */
    private String remark;

    @TableLogic
    private Integer deleted;

    private String createBy;
    private String updateBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;


    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getBatchId() { return batchId; }
    public void setBatchId(String batchId) { this.batchId = batchId; }
    public Long getAgentId() { return agentId; }
    public void setAgentId(Long agentId) { this.agentId = agentId; }
    public Long getCardTypeId() { return cardTypeId; }
    public void setCardTypeId(Long cardTypeId) { this.cardTypeId = cardTypeId; }
    public String getTypeName() { return typeName; }
    public void setTypeName(String typeName) { this.typeName = typeName; }
    public Integer getCards() { return cards; }
    public void setCards(Integer cards) { this.cards = cards; }
    public Integer getDaysEach() { return daysEach; }
    public void setDaysEach(Integer daysEach) { this.daysEach = daysEach; }
    public Integer getHoursEach() { return hoursEach; }
    public void setHoursEach(Integer hoursEach) { this.hoursEach = hoursEach; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public void setUnitPrice(BigDecimal unitPrice) { this.unitPrice = unitPrice; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
    public String getRemark() { return remark; }
    public void setRemark(String remark) { this.remark = remark; }

    public Integer getDeleted() { return deleted; }
    public void setDeleted(Integer deleted) { this.deleted = deleted; }
    public String getCreateBy() { return createBy; }
    public void setCreateBy(String createBy) { this.createBy = createBy; }
    public String getUpdateBy() { return updateBy; }
    public void setUpdateBy(String updateBy) { this.updateBy = updateBy; }
    public LocalDateTime getCreateTime() { return createTime; }
    public void setCreateTime(LocalDateTime createTime) { this.createTime = createTime; }
    public LocalDateTime getUpdateTime() { return updateTime; }
    public void setUpdateTime(LocalDateTime updateTime) { this.updateTime = updateTime; }
}
