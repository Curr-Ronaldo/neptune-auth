package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * Neptune 客户端用户账号（辅助登录界面的「用户名 + 密码」）。
 *
 * 注册 / 登录 / 改密 / 充值都在客户端完成；这里只做后台管理与统计。
 */
@TableName("client_user")
public class ClientUser {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 登录用户名 */
    private String username;

    /** BCrypt 密码密文 */
    private String password;

    /** 绑定的设备指纹 */
    private String machineCode;

    /** 账号有效期（卡密充值累加，心跳按它判定是否还能用） */
    private LocalDateTime expireTime;

    /** 超级密码（改密用；注册时默认等于登录密码） */
    private String superPassword;

    /** 已解绑次数（配 neptune.auth.unbind.quota 判定剩余次数） */
    private Integer unbindCount;

    /** 最后一次解绑时间（冷却判定） */
    private LocalDateTime lastUnbindTime;

    /** active | banned */
    private String status;

    /** 封停原因 */
    private String banReason;

    /** 1 启用，0 停用 */
    private Integer enabled;

    private LocalDateTime lastLoginTime;
    private String lastLoginIp;
    private LocalDateTime lastHeartbeat;
    private String lastHeartbeatIp;
    private String registerIp;
    private String remark;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }

    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }

    public String getMachineCode() { return machineCode; }
    public void setMachineCode(String machineCode) { this.machineCode = machineCode; }

    public LocalDateTime getExpireTime() { return expireTime; }
    public void setExpireTime(LocalDateTime expireTime) { this.expireTime = expireTime; }

    public String getSuperPassword() { return superPassword; }
    public void setSuperPassword(String superPassword) { this.superPassword = superPassword; }

    public Integer getUnbindCount() { return unbindCount; }
    public void setUnbindCount(Integer unbindCount) { this.unbindCount = unbindCount; }

    public LocalDateTime getLastUnbindTime() { return lastUnbindTime; }
    public void setLastUnbindTime(LocalDateTime lastUnbindTime) { this.lastUnbindTime = lastUnbindTime; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getBanReason() { return banReason; }
    public void setBanReason(String banReason) { this.banReason = banReason; }

    public Integer getEnabled() { return enabled; }
    public void setEnabled(Integer enabled) { this.enabled = enabled; }

    public LocalDateTime getLastLoginTime() { return lastLoginTime; }
    public void setLastLoginTime(LocalDateTime lastLoginTime) { this.lastLoginTime = lastLoginTime; }

    public String getLastLoginIp() { return lastLoginIp; }
    public void setLastLoginIp(String lastLoginIp) { this.lastLoginIp = lastLoginIp; }

    public LocalDateTime getLastHeartbeat() { return lastHeartbeat; }
    public void setLastHeartbeat(LocalDateTime lastHeartbeat) { this.lastHeartbeat = lastHeartbeat; }

    public String getLastHeartbeatIp() { return lastHeartbeatIp; }
    public void setLastHeartbeatIp(String lastHeartbeatIp) { this.lastHeartbeatIp = lastHeartbeatIp; }

    public String getRegisterIp() { return registerIp; }
    public void setRegisterIp(String registerIp) { this.registerIp = registerIp; }

    public String getRemark() { return remark; }
    public void setRemark(String remark) { this.remark = remark; }

    public Integer getDeleted() { return deleted; }
    public void setDeleted(Integer deleted) { this.deleted = deleted; }

    public LocalDateTime getCreateTime() { return createTime; }
    public void setCreateTime(LocalDateTime createTime) { this.createTime = createTime; }

    public LocalDateTime getUpdateTime() { return updateTime; }
    public void setUpdateTime(LocalDateTime updateTime) { this.updateTime = updateTime; }
}
