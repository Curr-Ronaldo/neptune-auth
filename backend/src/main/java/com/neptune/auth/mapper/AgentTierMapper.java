package com.neptune.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.neptune.auth.domain.entity.AgentTier;
import org.apache.ibatis.annotations.Mapper;

/**
 * 代理等级档位
 */
@Mapper
public interface AgentTierMapper extends BaseMapper<AgentTier> {
}