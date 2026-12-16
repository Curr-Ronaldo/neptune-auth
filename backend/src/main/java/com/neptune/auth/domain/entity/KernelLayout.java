package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 内核 _EPROCESS 布局表：按 ntkrnlmp.pdb 的 GUID+Age 索引。
 * 字段与客户端 tools/kernel_layouts.json 的记录一致（create_time 是 _EPROCESS.CreateTime 偏移，不是时间戳）。
 */
@TableName("kernel_layout")
public class KernelLayout {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String guid;
    private Integer imageAge;
    private String pdbName;
    private Integer eprocessSize;
    private Integer pid;
    private Integer vm;
    private Integer sectionBase;
    private Integer createTime;
    private Integer fullSize;
    private Integer instance;
    private Integer instanceSize;
    private Integer workingSet;
    private Integer workingSetWidth;
    private String supportKind;
    private Integer enabled;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getGuid() { return guid; }
    public void setGuid(String guid) { this.guid = guid; }
    public Integer getImageAge() { return imageAge; }
    public void setImageAge(Integer imageAge) { this.imageAge = imageAge; }
    public String getPdbName() { return pdbName; }
    public void setPdbName(String pdbName) { this.pdbName = pdbName; }
    public Integer getEprocessSize() { return eprocessSize; }
    public void setEprocessSize(Integer eprocessSize) { this.eprocessSize = eprocessSize; }
    public Integer getPid() { return pid; }
    public void setPid(Integer pid) { this.pid = pid; }
    public Integer getVm() { return vm; }
    public void setVm(Integer vm) { this.vm = vm; }
    public Integer getSectionBase() { return sectionBase; }
    public void setSectionBase(Integer sectionBase) { this.sectionBase = sectionBase; }
    public Integer getCreateTime() { return createTime; }
    public void setCreateTime(Integer createTime) { this.createTime = createTime; }
    public Integer getFullSize() { return fullSize; }
    public void setFullSize(Integer fullSize) { this.fullSize = fullSize; }
    public Integer getInstance() { return instance; }
    public void setInstance(Integer instance) { this.instance = instance; }
    public Integer getInstanceSize() { return instanceSize; }
    public void setInstanceSize(Integer instanceSize) { this.instanceSize = instanceSize; }
    public Integer getWorkingSet() { return workingSet; }
    public void setWorkingSet(Integer workingSet) { this.workingSet = workingSet; }
    public Integer getWorkingSetWidth() { return workingSetWidth; }
    public void setWorkingSetWidth(Integer workingSetWidth) { this.workingSetWidth = workingSetWidth; }
    public String getSupportKind() { return supportKind; }
    public void setSupportKind(String supportKind) { this.supportKind = supportKind; }
    public Integer getEnabled() { return enabled; }
    public void setEnabled(Integer enabled) { this.enabled = enabled; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
