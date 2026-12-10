package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/** 系统设置（键值对） */
@TableName("system_setting")
public class SystemSetting {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 注意：字段名用 keyName，映射到列 k */
    @com.baomidou.mybatisplus.annotation.TableField("k")
    private String keyName;
    @com.baomidou.mybatisplus.annotation.TableField("v")
    private String keyValue;
    private String label;
    private LocalDateTime updateTime;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getKeyName() { return keyName; }
    public void setKeyName(String keyName) { this.keyName = keyName; }
    public String getKeyValue() { return keyValue; }
    public void setKeyValue(String keyValue) { this.keyValue = keyValue; }
    public String getLabel() { return label; }
    public void setLabel(String label) { this.label = label; }
    public LocalDateTime getUpdateTime() { return updateTime; }
    public void setUpdateTime(LocalDateTime updateTime) { this.updateTime = updateTime; }
}