package com.neptune.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.neptune.auth.domain.entity.ClientTrustLog;
import org.apache.ibatis.annotations.Mapper;

/**
 * 客户端信任分上报
 */
@Mapper
public interface ClientTrustLogMapper extends BaseMapper<ClientTrustLog> {
}
