package com.example.elderly.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.elderly.entity.Elder;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.util.List;
import java.util.Map;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.toolkit.Constants;

@Mapper
public interface ElderMapper extends BaseMapper<Elder> {
    // 按档案编号汇总，避免同一老人绑定多台设备时重复计人。
    @Select("""
        SELECT COUNT(*) AS total, COUNT(d.bind_elder_id) AS covered, COALESCE(SUM(d.online), 0) AS online
        FROM elder LEFT JOIN (
            SELECT bind_elder_id, COUNT(CASE WHEN status='ONLINE' THEN 1 END) AS online
            FROM device WHERE bind_elder_id IS NOT NULL GROUP BY bind_elder_id
        ) d ON d.bind_elder_id=elder.id
        ${ew.customSqlSegment}
        """)
    Map<String, Object> deviceCoverage(@Param(Constants.WRAPPER) Wrapper<Elder> conditions);

    @Select("""
        <script>SELECT id,community FROM care_resident WHERE id IN
        <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
        </script>
        """)
    List<Elder> communities(@Param("ids") List<Long> ids);
}
