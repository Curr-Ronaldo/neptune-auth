package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 卡密
 */
@TableName("agent_card")
public class AgentCard {

    @TableId(type = IdType.AUTO)
    private Long id;
    /** 卡密类型 ID */
    private Long cardTypeId;
    /** 归属代理商 ID */
    private Long agentId;

    /** 兑换到的 Neptune 用户 id（client_user.id），未兑换为 null */
    private Long userId;
    /** 卡密码，格式：前缀-32位大写十六进制 */
    private String code;
    /** 状态：unused / activated / expired / disabled */
    private String status;
    /** 生成批次号 */
    private String batchId;
    /** 快照：生成时的有效期天数 */
    private Integer durationDays;
    /** 快照：生成时的额外有效期小时数 */
    private Integer durationHours;
    /** 快照：生成时的单价（元/小时） */
    private BigDecimal unitPrice;
    /** 快照：生成时消耗的点数 */
    private BigDecimal pointsCost;
    /** 首次激活时间 */
    private LocalDateTime activatedTime;
    /** 到期时间 */
    private LocalDateTime expireTime;
    /** 绑定的机器码 */
    private String machineCode;
    /** 兑换（校验）次数 */
    private Integer redeemedCount;
    /** 最后一次兑换时间 */
    private LocalDateTime lastRedeemTime;
    /** 作废原因 */
    private String disabledReason;

    /** 封停来源：agent / admin / system */
    private String disabledBy;
    private Long disabledByAgentId;
    private Long disabledByAdminId;
    private Integer loginGuardLocked;
    private String loginGuardReason;
    private String loginGuardBy;
    private LocalDateTime loginGuardResetAt;

    @TableLogic
    private Integer deleted;

    private String createBy;
    private String updateBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;


    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getCardTypeId() { return cardTypeId; }
    public void setCardTypeId(Long cardTypeId) { this.cardTypeId = cardTypeId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }

    public Long getAgentId() { return agentId; }
    public void setAgentId(Long agentId) { this.agentId = agentId; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getBatchId() { return batchId; }
    public void setBatchId(String batchId) { this.batchId = batchId; }
    public Integer getDurationDays() { return durationDays; }
    public void setDurationDays(Integer durationDays) { this.durationDays = durationDays; }
    public Integer getDurationHours() { return durationHours; }
    public void setDurationHours(Integer durationHours) { this.durationHours = durationHours; }
    /** 总有效期（小时）= 天数×24 + 额外小时 */
    public int totalHours() {
        int d = durationDays == null ? 0 : durationDays;
        int h = durationHours == null ? 0 : durationHours;
        return d * 24 + h;
    }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public void setUnitPrice(BigDecimal unitPrice) { this.unitPrice = unitPrice; }
    public BigDecimal getPointsCost() { return pointsCost; }
    public void setPointsCost(BigDecimal pointsCost) { this.pointsCost = pointsCost; }
    public LocalDateTime getActivatedTime() { return activatedTime; }
    public void setActivatedTime(LocalDateTime activatedTime) { this.activatedTime = activatedTime; }
    public LocalDateTime getExpireTime() { return expireTime; }
    public void setExpireTime(LocalDateTime expireTime) { this.expireTime = expireTime; }
    public String getMachineCode() { return machineCode; }
    public void setMachineCode(String machineCode) { this.machineCode = machineCode; }
    public Integer getRedeemedCount() { return redeemedCount; }
    public void setRedeemedCount(Integer redeemedCount) { this.redeemedCount = redeemedCount; }
    public LocalDateTime getLastRedeemTime() { return lastRedeemTime; }
    public void setLastRedeemTime(LocalDateTime lastRedeemTime) { this.lastRedeemTime = lastRedeemTime; }
    public String getDisabledReason() { return disabledReason; }
    public void setDisabledReason(String disabledReason) { this.disabledReason = disabledReason; }

    public String getDisabledBy() { return disabledBy; }
    public void setDisabledBy(String disabledBy) { this.disabledBy = disabledBy; }
    public Long getDisabledByAgentId() { return disabledByAgentId; }
    public void setDisabledByAgentId(Long disabledByAgentId) { this.disabledByAgentId = disabledByAgentId; }
    public Long getDisabledByAdminId() { return disabledByAdminId; }
    public void setDisabledByAdminId(Long disabledByAdminId) { this.disabledByAdminId = disabledByAdminId; }
    public Integer getLoginGuardLocked() { return loginGuardLocked; }
    public void setLoginGuardLocked(Integer loginGuardLocked) { this.loginGuardLocked = loginGuardLocked; }
    public String getLoginGuardReason() { return loginGuardReason; }
    public void setLoginGuardReason(String loginGuardReason) { this.loginGuardReason = loginGuardReason; }
    public String getLoginGuardBy() { return loginGuardBy; }
    public void setLoginGuardBy(String loginGuardBy) { this.loginGuardBy = loginGuardBy; }
    public LocalDateTime getLoginGuardResetAt() { return loginGuardResetAt; }
    public void setLoginGuardResetAt(LocalDateTime loginGuardResetAt) { this.loginGuardResetAt = loginGuardResetAt; }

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
