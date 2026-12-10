package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 兑换记录（Neptune 客户端每次校验写一条）
 */
@TableName("agent_redeem_order")
public class AgentRedeemOrder {

    @TableId(type = IdType.AUTO)
    private Long id;
    /** 兑换单号 */
    private String orderNo;
    /** 卡密 ID */
    private Long cardId;
    /** 卡密码（冗余） */
    private String cardCode;
    /** 卡密类型 ID */
    private Long cardTypeId;
    /** 快照：类型名称 */
    private String cardTypeName;
    /** 归属代理商 ID */
    private Long agentId;
    /** 客户端机器码 */
    private String machineCode;
    /** 客户端 IP */
    private String clientIp;
    /** 校验结果：ok / fail */
    private String result;
    /** 结果说明 */
    private String message;
    /** 创建时间 */
    private LocalDateTime createTime;


    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getOrderNo() { return orderNo; }
    public void setOrderNo(String orderNo) { this.orderNo = orderNo; }
    public Long getCardId() { return cardId; }
    public void setCardId(Long cardId) { this.cardId = cardId; }
    public String getCardCode() { return cardCode; }
    public void setCardCode(String cardCode) { this.cardCode = cardCode; }
    public Long getCardTypeId() { return cardTypeId; }
    public void setCardTypeId(Long cardTypeId) { this.cardTypeId = cardTypeId; }
    public String getCardTypeName() { return cardTypeName; }
    public void setCardTypeName(String cardTypeName) { this.cardTypeName = cardTypeName; }
    public Long getAgentId() { return agentId; }
    public void setAgentId(Long agentId) { this.agentId = agentId; }
    public String getMachineCode() { return machineCode; }
    public void setMachineCode(String machineCode) { this.machineCode = machineCode; }
    public String getClientIp() { return clientIp; }
    public void setClientIp(String clientIp) { this.clientIp = clientIp; }
    public String getResult() { return result; }
    public void setResult(String result) { this.result = result; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
    public LocalDateTime getCreateTime() { return createTime; }
    public void setCreateTime(LocalDateTime createTime) { this.createTime = createTime; }
}
