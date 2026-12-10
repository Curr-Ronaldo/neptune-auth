package com.neptune.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.neptune.auth.domain.entity.Admin;
import org.apache.ibatis.annotations.Mapper;

/**
 * 管理员账号
 */
@Mapper
public interface AdminMapper extends BaseMapper<Admin> {
}
