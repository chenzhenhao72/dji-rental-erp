package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.XgjRegion;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

@Repository
public interface RegionRepository extends BaseMapper<XgjRegion> {

    @Select("SELECT DISTINCT prov_id, prov_name FROM xgj_region ORDER BY prov_id")
    List<Map<String, Object>> selectProvinces();

    @Select("SELECT DISTINCT city_id, city_name FROM xgj_region WHERE prov_id = #{provId} ORDER BY city_id")
    List<Map<String, Object>> selectCitiesByProvId(@Param("provId") Integer provId);

    @Select("SELECT DISTINCT prov_id, prov_name FROM xgj_region WHERE prov_name LIKE concat('%',#{keyword},'%') ORDER BY prov_id")
    List<Map<String, Object>> searchProvince(@Param("keyword") String keyword);

    @Select("SELECT DISTINCT city_id, city_name FROM xgj_region WHERE prov_id = #{provId} AND city_name LIKE concat('%',#{keyword},'%') ORDER BY city_id")
    List<Map<String, Object>> searchCity(@Param("provId") Integer provId, @Param("keyword") String keyword);

    @Select("SELECT DISTINCT area_id, area_name FROM xgj_region WHERE city_id = #{cityId} ORDER BY area_id")
    List<Map<String, Object>> selectAreasByCityId(@Param("cityId") Integer cityId);

    @Select("SELECT DISTINCT area_id, area_name FROM xgj_region WHERE city_id = #{cityId} AND area_name LIKE concat('%',#{keyword},'%') ORDER BY area_id")
    List<Map<String, Object>> searchArea(@Param("cityId") Integer cityId, @Param("keyword") String keyword);
}
