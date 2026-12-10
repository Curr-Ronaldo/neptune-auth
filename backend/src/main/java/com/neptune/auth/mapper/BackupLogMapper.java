package com.neptune.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.neptune.auth.domain.entity.BackupLog;
import org.apache.ibatis.annotations.Mapper;

/**
 * 数据库备份日志
 */
@Mapper
public interface BackupLogMapper extends BaseMapper<BackupLog> {
}
