package com.neptune.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.neptune.auth.domain.entity.AgentRedeemOrder;
import org.apache.ibatis.annotations.Mapper;

/**
 * 兑换记录
 */
@Mapper
public interface AgentRedeemOrderMapper extends BaseMapper<AgentRedeemOrder> {
}
