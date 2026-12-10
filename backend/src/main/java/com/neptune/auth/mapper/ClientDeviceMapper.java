package com.neptune.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.neptune.auth.domain.entity.ClientDevice;
import org.apache.ibatis.annotations.Mapper;

/**
 * 客户端设备指纹
 */
@Mapper
public interface ClientDeviceMapper extends BaseMapper<ClientDevice> {
}
