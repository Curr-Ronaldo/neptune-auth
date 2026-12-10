package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 代理商。
 */
@TableName("agent")
public class Agent {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 登录账号 */
    private String username;

    /** BCrypt 密码密文 */
    private String password;

    /** 账户余额（元） */
    private BigDecimal balance;

    /** 折扣系数：0.70 表示七折 */
    private BigDecimal discount;

    /** 平台基准单价（元/天） */
    private BigDecimal unitPrice;

    /** 是否启用：1 启用，0 停用 */
    private Integer enabled;

    /** 单批次最大张数 */
    private Integer maxBatch;

    /** 是否允许自建卡密类型：1 允许，0 只读 */
    private Integer canCreateType;

    /** 是否强制改密：1 是，0 否 */
    private Integer mustChangePwd;

    /** 累计充值金额（只增不减，用于自动升档） */
    private BigDecimal totalRecharge;

    /** 1 = 管理员手动指定档位，不参与自动升档 */
    private Integer manualTier;
    /** 上级代理 ID，NULL = 根代理 */
    private Long parentId;

    /** 最后登录时间 */
    private LocalDateTime lastLoginTime;

    /** 最后登录 IP */
    private String lastLoginIp;

    @TableLogic
    private Integer deleted;

    private String createBy;
    private String updateBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }

    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }

    public BigDecimal getBalance() { return balance; }
    public void setBalance(BigDecimal balance) { this.balance = balance; }

    public BigDecimal getDiscount() { return discount; }
    public void setDiscount(BigDecimal discount) { this.discount = discount; }

    public BigDecimal getUnitPrice() { return unitPrice; }
    public void setUnitPrice(BigDecimal unitPrice) { this.unitPrice = unitPrice; }

    public Integer getEnabled() { return enabled; }
    public void setEnabled(Integer enabled) { this.enabled = enabled; }

    public Integer getMaxBatch() { return maxBatch; }
    public void setMaxBatch(Integer maxBatch) { this.maxBatch = maxBatch; }

    public Integer getCanCreateType() { return canCreateType; }
    public void setCanCreateType(Integer canCreateType) { this.canCreateType = canCreateType; }

    public Integer getMustChangePwd() { return mustChangePwd; }
    public void setMustChangePwd(Integer mustChangePwd) { this.mustChangePwd = mustChangePwd; }

    public Long getParentId() { return parentId; }
    public void setParentId(Long parentId) { this.parentId = parentId; }
    public LocalDateTime getLastLoginTime() { return lastLoginTime; }
    public void setLastLoginTime(LocalDateTime lastLoginTime) { this.lastLoginTime = lastLoginTime; }

    public String getLastLoginIp() { return lastLoginIp; }
    public void setLastLoginIp(String lastLoginIp) { this.lastLoginIp = lastLoginIp; }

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

    public BigDecimal getTotalRecharge() { return totalRecharge; }
    public void setTotalRecharge(BigDecimal totalRecharge) { this.totalRecharge = totalRecharge; }

    public Integer getManualTier() { return manualTier; }
    public void setManualTier(Integer manualTier) { this.manualTier = manualTier; }
}
