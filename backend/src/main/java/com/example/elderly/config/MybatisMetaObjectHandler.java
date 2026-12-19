package com.example.elderly.config;

import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import org.apache.ibatis.reflection.MetaObject;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * MyBatis-Plus 字段自动填充。
 *
 * <p>项目里 6 个实体都写了 {@code @TableField(fill = FieldFill.INSERT/INSERT_UPDATE)}，
 * 但没有这个处理器，注解等于摆设：新增记录的 create_time 是 NULL，
 * 编辑后 update_time 也不会刷新（审计时间不可信）。</p>
 *
 * <p>插入用 strict 版本（只在字段为 null 时填，不覆盖手工指定值）；
 * 更新必须强制覆盖——从库里查出来的实体 updateTime 已经有值，
 * strictUpdateFill 会直接跳过，这正是「编辑后时间不变」的原因。</p>
 */
@Component
public class MybatisMetaObjectHandler implements MetaObjectHandler {

    private static final String CREATE_TIME = "createTime";
    private static final String UPDATE_TIME = "updateTime";

    @Override
    public void insertFill(MetaObject metaObject) {
        LocalDateTime now = LocalDateTime.now();
        strictInsertFill(metaObject, CREATE_TIME, LocalDateTime.class, now);
        strictInsertFill(metaObject, UPDATE_TIME, LocalDateTime.class, now);
    }

    @Override
    public void updateFill(MetaObject metaObject) {
        if (metaObject.hasSetter(UPDATE_TIME)) {
            setFieldValByName(UPDATE_TIME, LocalDateTime.now(), metaObject);
        }
    }
}
