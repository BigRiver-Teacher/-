package com.example.elderly.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.elderly.entity.Alert;
import org.apache.ibatis.annotations.*;

@Mapper
public interface AlertMapper extends BaseMapper<Alert> {
    @Select("SELECT real_name FROM user WHERE id=#{id} AND deleted=0 AND status='active'")
    String operatorName(@Param("id") Long id);

    @Select("SELECT id, elder_id, status, workflow_node, archived_at FROM alert WHERE id=#{id} AND is_deleted=0 FOR UPDATE")
    Alert lockForHandling(@Param("id") Long id);

    @Select("SELECT id, elder_id FROM alert WHERE detection_task_id=#{task} AND event_id=#{event} AND is_deleted=0 FOR UPDATE")
    Alert lockEvent(@Param("task") String task, @Param("event") Long event);
}
