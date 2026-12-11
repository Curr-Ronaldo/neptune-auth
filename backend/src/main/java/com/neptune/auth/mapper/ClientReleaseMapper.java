package com.neptune.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.neptune.auth.domain.entity.ClientRelease;
import org.apache.ibatis.annotations.Mapper;

/**
 * 客户端版本发布
 */
@Mapper
public interface ClientReleaseMapper extends BaseMapper<ClientRelease> {
}
