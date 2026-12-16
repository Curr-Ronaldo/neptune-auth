package com.neptune.auth.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AgentLoginGuardMapper {
    @Select("SELECT id FROM agent WHERE id=#{agentId} FOR UPDATE")
    Long lockAgentRow(@Param("agentId") Long agentId);

    @Select("SELECT COUNT(*) FROM agent_login_failure_guard WHERE agent_id=#{agentId} AND frozen_at IS NOT NULL")
    int frozenCount(@Param("agentId") Long agentId);

    @Delete("DELETE FROM agent_login_failure_guard WHERE agent_id=#{agentId}")
    int clearFailures(@Param("agentId") Long agentId);
}
