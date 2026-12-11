package com.neptune.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.neptune.auth.domain.entity.ReleaseChannel;
import org.apache.ibatis.annotations.Mapper;

/**
 * 发布渠道
 */
@Mapper
public interface ReleaseChannelMapper extends BaseMapper<ReleaseChannel> {
}
