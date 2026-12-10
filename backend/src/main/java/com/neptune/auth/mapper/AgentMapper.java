package com.neptune.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.neptune.auth.domain.entity.Agent;
import org.apache.ibatis.annotations.Mapper;

/**
 * 代理商
 */
@Mapper
public interface AgentMapper extends BaseMapper<Agent> {
}
