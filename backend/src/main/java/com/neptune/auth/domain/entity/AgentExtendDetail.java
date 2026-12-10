package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/** 批量加时明细（精确回滚） */
@TableName("admin_extend_detail")
public class AgentExtendDetail {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String batchNo;
    private Long cardId;
    private String machineCode;
    private LocalDateTime oldExpire;
    private LocalDateTime newExpire;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getBatchNo() { return batchNo; }
    public void setBatchNo(String batchNo) { this.batchNo = batchNo; }
    public Long getCardId() { return cardId; }
    public void setCardId(Long cardId) { this.cardId = cardId; }
    public String getMachineCode() { return machineCode; }
    public void setMachineCode(String machineCode) { this.machineCode = machineCode; }
    public LocalDateTime getOldExpire() { return oldExpire; }
    public void setOldExpire(LocalDateTime oldExpire) { this.oldExpire = oldExpire; }
    public LocalDateTime getNewExpire() { return newExpire; }
    public void setNewExpire(LocalDateTime newExpire) { this.newExpire = newExpire; }
}
