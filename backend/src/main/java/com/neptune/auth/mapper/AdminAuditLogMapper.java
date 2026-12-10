package com.neptune.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.neptune.auth.domain.entity.AdminAuditLog;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface AdminAuditLogMapper extends BaseMapper<AdminAuditLog> {
}
