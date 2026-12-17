package com.example.elderly.mapper;

import com.example.elderly.dto.map.MapElderDTO;
import com.example.elderly.dto.map.MapRelationDTO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 地图预览数据查询。只读，不承载任何写操作。
 */
@Mapper
public interface MapMapper {

    @Select("SELECT id, name, age, gender, address, residence_type, remark " +
            "FROM elder WHERE deleted = 0 ORDER BY id")
    List<MapElderDTO> selectElders();

    @Select("SELECT ee.elder_id AS elderId, ex.id AS id, ex.name AS name, ex.title AS title " +
            "FROM elder_expert ee JOIN expert ex ON ex.id = ee.expert_id " +
            "WHERE ee.is_deleted = 0 ORDER BY ee.elder_id, ex.id")
    List<MapRelationDTO> selectElderExperts();

    @Select("SELECT ec.elder_id AS elderId, cg.id AS id, cg.name AS name, cg.position AS title " +
            "FROM elder_caregiver ec JOIN caregiver cg ON cg.id = ec.caregiver_id " +
            "WHERE ec.is_deleted = 0 ORDER BY ec.elder_id, cg.id")
    List<MapRelationDTO> selectElderCaregivers();
}
