package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.example.elderly.dto.healthNote.HealthNoteAddDTO;
import com.example.elderly.dto.healthNote.HealthNoteQueryDTO;
import com.example.elderly.entity.FallRecord;
import com.example.elderly.entity.GaitRecord;
import com.example.elderly.entity.HealthNote;
import com.example.elderly.mapper.HealthNoteMapper;
import com.example.elderly.service.IHealthNoteService;
import com.example.elderly.util.DataScopeUtil;
import com.example.elderly.util.LoginUserUtil;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.List;

@Service
public class HealthNoteServiceImpl extends ServiceImpl<HealthNoteMapper, HealthNote> implements IHealthNoteService {
    @jakarta.annotation.Resource
    private org.springframework.context.ApplicationEventPublisher careEvents;
    private void reassess(Long elder){
        if(careEvents!=null && elder!=null)careEvents.publishEvent(new com.example.elderly.care.CareChanged(elder));
    }


    @Resource
    private DataScopeUtil dataScopeUtil;

    @Override
    public IPage<HealthNote> pageList(HealthNoteQueryDTO dto) {
        Page<HealthNote> page = new Page<>(dto.getPage(), dto.getSize());
        LambdaQueryWrapper<HealthNote> wrapper = Wrappers.lambdaQuery();
        wrapper.eq(dto.getElderId() != null, HealthNote::getElderId, dto.getElderId())
                .orderByDesc(HealthNote::getRecordTime).orderByDesc(HealthNote::getId);
        wrapper.like(StringUtils.hasText(dto.getElderName()),
                     HealthNote::getElderName,dto.getElderName())
                .eq(StringUtils.hasText(dto.getNoteType()),
                      HealthNote::getNoteType,dto.getNoteType())
                .eq(StringUtils.hasText(dto.getImportance()),
                        HealthNote::getImportance,dto.getImportance())
                .eq(StringUtils.hasText(dto.getFollowStatus()),
                        HealthNote::getFallowStatus,dto.getFollowStatus())
                .ge(dto.getStartRecordTime()!=null,
                        HealthNote::getRecordTime,dto.getStartRecordTime())
                // 结束日期包含当天全天
                .lt(dto.getEndRecordTime()!=null,
                        HealthNote::getRecordTime,
                        dto.getEndRecordTime() == null ? null
                                : dto.getEndRecordTime().toLocalDate().plusDays(1).atStartOfDay());
        // 数据范围过滤：非管理员仅能访问其服务关系内老人的记录
        List<Long> elderIds = dataScopeUtil.getAccessibleElderIds(LoginUserUtil.getUserId());
        if (elderIds != null) {
            if (elderIds.isEmpty()) {
                wrapper.in(HealthNote::getElderId, Collections.singletonList(-1L));
            } else {
                wrapper.in(HealthNote::getElderId, elderIds);
            }
        }
        baseMapper.selectPage(page,wrapper);
        dataScopeUtil.fillMissingNames(page.getRecords(), HealthNote::getElderId, HealthNote::getElderName, HealthNote::setElderName);
        return page;
    }

    @Override
    public Long add(HealthNoteAddDTO dto) {
        String elderName = dataScopeUtil.requireElderName(dto.getElderId());
        HealthNote note = new HealthNote();
        note.setElderId(dto.getElderId());
        note.setElderName(elderName);
        note.setRecordTime(dto.getRecordTime());
        note.setNoteType(dto.getNoteType());
        note.setContent(dto.getContent());
        note.setImportance(dto.getImportance());
        note.setFallowStatus(dto.getFallowStatus());
        note.setRecorder(dto.getRecorder());
        save(note);
        reassess(note.getElderId());
        return note.getId();
    }

    @Override
    public Boolean deleteById(Long id) {
        HealthNote note = getById(id);
        if(note==null){
            return false;
        }
        // 归属校验：非管理员只能删除本人服务对象的健康备注
        dataScopeUtil.assertElderAccessible(note.getElderId());
        boolean removed=removeById(id);
        if(removed)reassess(note.getElderId());
        return removed;
    }
}
