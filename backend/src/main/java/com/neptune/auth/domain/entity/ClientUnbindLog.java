package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/** 客户端解绑审计：谁在什么时间、用什么机器码解绑了哪个账号 */
@TableName("client_unbind_log")
public class ClientUnbindLog {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String username;
    private String hwid;
    private String ip;
    /** ok / fail */
    private String result;
    private String message;
    /** self（自助，扣时长）/ agent（代理解绑，免费）/ admin */
    private String mode;
    /** 本次解绑扣除的授权小时数（代理解绑为 0） */
    private Integer deductHours;
    private LocalDateTime createTime;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getHwid() { return hwid; }
    public void setHwid(String hwid) { this.hwid = hwid; }
    public String getIp() { return ip; }
    public void setIp(String ip) { this.ip = ip; }
    public String getResult() { return result; }
    public void setResult(String result) { this.result = result; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
    public String getMode() { return mode; }
    public void setMode(String mode) { this.mode = mode; }
    public Integer getDeductHours() { return deductHours; }
    public void setDeductHours(Integer deductHours) { this.deductHours = deductHours; }
    public LocalDateTime getCreateTime() { return createTime; }
    public void setCreateTime(LocalDateTime createTime) { this.createTime = createTime; }
}
