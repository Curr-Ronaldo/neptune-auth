package com.neptune.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.neptune.auth.domain.entity.ClientPinReport;
import org.apache.ibatis.annotations.Mapper;

/**
 * 客户端证书 pin 上报
 */
@Mapper
public interface ClientPinReportMapper extends BaseMapper<ClientPinReport> {
}
