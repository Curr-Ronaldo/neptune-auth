package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 卡密类型（有效期天数自己加）
 */
@TableName("agent_card_type")
public class AgentCardType {

    @TableId(type = IdType.AUTO)
    private Long id;
    /** 归属代理商 ID，0 表示平台公共类型 */
    private Long agentId;
    /** 类型名称，例如「月卡-30天」 */
    private String name;
    /** 卡密前缀，例如 NEP */
    private String prefix;
    /** 有效期天数 */
    private Integer durationDays;
    /** 额外有效期小时数（与天数叠加，支持纯小时卡种） */
    private Integer durationHours;
    /** 每天消耗点数 */
    private BigDecimal pointsPerDay;
    /** 代理商单价（元/天） */
    private BigDecimal unitPrice;
    /** 平台基准单价（元/天），仅用于展示划线价 */
    private BigDecimal originalPrice;
    /** 是否启用：1 启用，0 停用 */
    private Integer enabled;
    /** 一机一次：1 开启后同一台机器只能激活一次该类型卡密（换账号/新注册账号同样受限） */
    private Integer oncePerMachine;
    /** 排序值，越小越靠前 */
    private Integer sortOrder;
    /** 备注 */
    private String remark;

    @TableLogic
    private Integer deleted;

    private String createBy;
    private String updateBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;


    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getAgentId() { return agentId; }
    public void setAgentId(Long agentId) { this.agentId = agentId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getPrefix() { return prefix; }
    public void setPrefix(String prefix) { this.prefix = prefix; }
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
    public BigDecimal getPointsPerDay() { return pointsPerDay; }
    public void setPointsPerDay(BigDecimal pointsPerDay) { this.pointsPerDay = pointsPerDay; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public void setUnitPrice(BigDecimal unitPrice) { this.unitPrice = unitPrice; }
    public BigDecimal getOriginalPrice() { return originalPrice; }
    public void setOriginalPrice(BigDecimal originalPrice) { this.originalPrice = originalPrice; }
    public Integer getEnabled() { return enabled; }
    public void setEnabled(Integer enabled) { this.enabled = enabled; }
    public Integer getOncePerMachine() { return oncePerMachine; }
    public void setOncePerMachine(Integer oncePerMachine) { this.oncePerMachine = oncePerMachine; }
    public Integer getSortOrder() { return sortOrder; }
    public void setSortOrder(Integer sortOrder) { this.sortOrder = sortOrder; }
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
