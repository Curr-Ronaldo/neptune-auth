package com.neptune.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.neptune.auth.domain.entity.ClientSession;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ClientSessionMapper extends BaseMapper<ClientSession> {
}