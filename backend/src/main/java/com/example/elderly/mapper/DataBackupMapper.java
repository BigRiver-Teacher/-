package com.example.elderly.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.elderly.entity.DataBackup;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

public interface DataBackupMapper extends BaseMapper<DataBackup> {
    @Update("""
        UPDATE backup_run SET backup_id=#{backup.id},file_name=#{backup.fileName}
        WHERE scheduled_at=#{slot} AND status='RUNNING' AND backup_id IS NULL
        """)
    int attach(@Param("slot") LocalDateTime slot, @Param("backup") DataBackup backup);

    @Select("""
        <script>SELECT backup_id AS id, status AS verification FROM backup_run WHERE backup_id IN
        <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
        </script>
        """)
    List<DataBackup> verifications(@Param("ids") List<Long> ids);

    @Select("SELECT status FROM backup_run WHERE backup_id=#{id}")
    String verification(@Param("id") Long id);
}
