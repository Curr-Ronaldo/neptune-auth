package com.neptune.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.neptune.auth.domain.entity.ClientUser;
import org.apache.ibatis.annotations.Mapper;

/**
 * Neptune 客户端用户
 */
@Mapper
public interface ClientUserMapper extends BaseMapper<ClientUser> {
}
