package com.neptune.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.neptune.auth.domain.entity.ClientUnbindLog;
import org.apache.ibatis.annotations.Mapper;

/**
 * 客户端解绑审计
 */
@Mapper
public interface ClientUnbindLogMapper extends BaseMapper<ClientUnbindLog> {
}
