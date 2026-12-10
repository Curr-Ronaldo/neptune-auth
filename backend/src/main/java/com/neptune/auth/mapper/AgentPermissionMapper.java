package com.neptune.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.neptune.auth.domain.entity.AgentPermission;
import org.apache.ibatis.annotations.Mapper;

/**
 * 代理权限项
 */
@Mapper
public interface AgentPermissionMapper extends BaseMapper<AgentPermission> {
}
