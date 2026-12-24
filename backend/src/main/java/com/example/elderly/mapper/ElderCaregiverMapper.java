package com.example.elderly.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.elderly.entity.ElderCaregiver;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface ElderCaregiverMapper extends BaseMapper<ElderCaregiver> {

    @Select("SELECT DISTINCT r.elder_id FROM care_active_relation r JOIN care_resident e ON r.elder_id=e.id AND r.community=e.community WHERE r.user_id=#{userId}")
    List<Long> selectElderIdsByCaregiverUserId(@Param("userId") Long userId);
}
