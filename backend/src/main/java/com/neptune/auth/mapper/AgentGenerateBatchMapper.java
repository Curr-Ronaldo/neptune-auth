package com.neptune.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.neptune.auth.domain.entity.AgentGenerateBatch;
import org.apache.ibatis.annotations.Mapper;

/**
 * 生成批次
 */
@Mapper
public interface AgentGenerateBatchMapper extends BaseMapper<AgentGenerateBatch> {
}
