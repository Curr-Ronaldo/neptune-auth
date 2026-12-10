package com.neptune.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.neptune.auth.domain.entity.ReleaseLog;
import org.apache.ibatis.annotations.Mapper;

/**
 * 版本发布日志
 */
@Mapper
public interface ReleaseLogMapper extends BaseMapper<ReleaseLog> {
}
