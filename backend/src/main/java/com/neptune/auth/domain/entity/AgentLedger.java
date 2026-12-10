package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 余额流水（只有 create_time，无 update_time / deleted）
 */
@TableName("agent_ledger")
public class AgentLedger {

    @TableId(type = IdType.AUTO)
    private Long id;
    /** 代理商 ID */
    private Long agentId;
    /** 变动金额：正数入账，负数扣款 */
    private BigDecimal amount;
    /** 变动后余额 */
    private BigDecimal balanceAfter;
    /** 业务类型：generate / refund / recharge / adjust */
    private String bizType;
    /** 当时单价 */
    private BigDecimal unitPrice;
    /** 关联单号 */
    private String ref;
    /** 备注 */
    private String remark;
    /** 操作者 */
    private String operator;
    /** 创建时间 */
    private LocalDateTime createTime;


    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getAgentId() { return agentId; }
    public void setAgentId(Long agentId) { this.agentId = agentId; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
    public BigDecimal getBalanceAfter() { return balanceAfter; }
    public void setBalanceAfter(BigDecimal balanceAfter) { this.balanceAfter = balanceAfter; }
    public String getBizType() { return bizType; }
    public void setBizType(String bizType) { this.bizType = bizType; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public void setUnitPrice(BigDecimal unitPrice) { this.unitPrice = unitPrice; }
    public String getRef() { return ref; }
    public void setRef(String ref) { this.ref = ref; }
    public String getRemark() { return remark; }
    public void setRemark(String remark) { this.remark = remark; }
    public String getOperator() { return operator; }
    public void setOperator(String operator) { this.operator = operator; }
    public LocalDateTime getCreateTime() { return createTime; }
    public void setCreateTime(LocalDateTime createTime) { this.createTime = createTime; }
}
