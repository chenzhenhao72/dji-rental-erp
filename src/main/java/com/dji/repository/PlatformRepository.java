package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.Platform;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 运营平台数据访问层。
 */
@Mapper
@Repository
public interface PlatformRepository extends BaseMapper<Platform> {

    /**
     * 查询所有未删除的平台列表。
     */
    @Select("SELECT * FROM platform WHERE delete_status = 0 ORDER BY sort_order ASC, create_time DESC")
    List<Platform> findAll();

    /**
     * 根据平台代码查询。
     */
    @Select("SELECT * FROM platform WHERE code = #{code} AND delete_status = 0 LIMIT 1")
    Platform findByCode(@Param("code") String code);
}