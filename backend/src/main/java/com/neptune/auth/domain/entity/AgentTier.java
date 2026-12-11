package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 代理等级档位。
 *
 * 等级越高 discount 越小（越便宜），累计充值达到 threshold 时自动升档。
 */
@TableName("agent_tier")
public class AgentTier {

    @TableId(type = IdType.AUTO)
    private Long id;
    /** 所属总代理线：0 = 平台默认档 */
    private Long rootAgentId;

    /** 等级序号，1 = 最低 */
    private Integer level;

    /** 档位名称 */
    private String name;

    /** 英文缩写 */
    private String code;

    /** 折扣系数：0.50 表示五折 */
    private BigDecimal discount;

    /** 单批次最大张数 */
    private Integer maxBatch;

    /** 1 = 可自建卡型，0 = 仅用已有 */
    private Integer canCreateType;

    /** 升档门槛：累计充值金额，0 = 默认档位 */
    private BigDecimal threshold;

    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    public Long getId() { return id; }
    public Long getRootAgentId() { return rootAgentId; }
    public void setRootAgentId(Long rootAgentId) { this.rootAgentId = rootAgentId; }
    public void setId(Long id) { this.id = id; }

    public Integer getLevel() { return level; }
    public void setLevel(Integer level) { this.level = level; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }

    public BigDecimal getDiscount() { return discount; }
    public void setDiscount(BigDecimal discount) { this.discount = discount; }

    public Integer getMaxBatch() { return maxBatch; }
    public void setMaxBatch(Integer maxBatch) { this.maxBatch = maxBatch; }

    public Integer getCanCreateType() { return canCreateType; }
    public void setCanCreateType(Integer canCreateType) { this.canCreateType = canCreateType; }

    public BigDecimal getThreshold() { return threshold; }
    public void setThreshold(BigDecimal threshold) { this.threshold = threshold; }

    public LocalDateTime getCreateTime() { return createTime; }
    public void setCreateTime(LocalDateTime createTime) { this.createTime = createTime; }

    public LocalDateTime getUpdateTime() { return updateTime; }
    public void setUpdateTime(LocalDateTime updateTime) { this.updateTime = updateTime; }
}