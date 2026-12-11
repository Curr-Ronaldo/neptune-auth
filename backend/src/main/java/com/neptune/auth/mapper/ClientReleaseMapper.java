package com.neptune.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.neptune.auth.domain.entity.ClientRelease;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 客户端版本发布
 */
@Mapper
public interface ClientReleaseMapper extends BaseMapper<ClientRelease> {

    /**
     * 物理清掉同版本的软删除记录：uk_version_channel 不含 deleted 列，
     * 逻辑删除后残留的行会让重新登记撞唯一键。
     */
    @Delete("DELETE FROM client_release WHERE version = #{version} AND channel = #{channel} AND deleted = 1")
    int purgeDeleted(@Param("version") String version, @Param("channel") String channel);
}
