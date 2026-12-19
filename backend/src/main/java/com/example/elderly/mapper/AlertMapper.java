package com.example.elderly.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.elderly.entity.Alert;
import org.apache.ibatis.annotations.*;

@Mapper
public interface AlertMapper extends BaseMapper<Alert> {
    @Select("SELECT id, elder_id FROM alert WHERE detection_task_id=#{task} AND event_id=#{event} AND is_deleted=0 FOR UPDATE")
    Alert lockEvent(@Param("task") String task, @Param("event") Long event);
}
