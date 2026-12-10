package com.neptune.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.neptune.auth.domain.entity.AgentLedger;
import org.apache.ibatis.annotations.Mapper;

/**
 * 余额流水
 */
@Mapper
public interface AgentLedgerMapper extends BaseMapper<AgentLedger> {
}
