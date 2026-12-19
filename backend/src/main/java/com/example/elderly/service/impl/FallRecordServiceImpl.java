package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.example.elderly.dto.fall.FallRecordAddDTO;
import com.example.elderly.dto.fall.FallRecordQueryDTO;
import com.example.elderly.dto.fall.FallRecordUpdateDTO;
import com.example.elderly.entity.FallRecord;
import com.example.elderly.mapper.FallRecordMapper;
import com.example.elderly.service.IFallRecordService;
import com.example.elderly.util.DataScopeUtil;
import com.example.elderly.util.LoginUserUtil;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.List;

@Service
public class FallRecordServiceImpl extends ServiceImpl<FallRecordMapper, FallRecord> implements IFallRecordService {
    @jakarta.annotation.Resource
    private org.springframework.context.ApplicationEventPublisher careEvents;
    private void reassess(Long elder){
        if(careEvents!=null && elder!=null)careEvents.publishEvent(new com.example.elderly.care.CareChanged(elder));
    }


    @Resource
    private DataScopeUtil dataScopeUtil;

    @Override
    public IPage<FallRecord> pageList(FallRecordQueryDTO dto) {
        Page<FallRecord> page = new Page<>(dto.getPage(), dto.getSize());
        LambdaQueryWrapper<FallRecord> wrapper = Wrappers.lambdaQuery();
        wrapper.like(StringUtils.hasText(dto.getElderName()),
                        FallRecord::getElderName,dto.getElderName())
                .eq(StringUtils.hasText(dto.getSeverity()),
                        FallRecord::getSeverity,dto.getSeverity())
                .eq(StringUtils.hasText(dto.getRecoverStatus()),
                        FallRecord::getRecoverStatus,dto.getRecoverStatus())
                .ge(dto.getStartFallTime()!=null,
                        FallRecord::getFallTime,dto.getStartFallTime())
                // 结束日期要包含当天全天：按次日零点做 < 比较，否则当天 00:00 之后的记录会被漏掉
                .lt(dto.getEndFallTime()!=null,
                        FallRecord::getFallTime,
                        dto.getEndFallTime() == null ? null
                                : dto.getEndFallTime().toLocalDate().plusDays(1).atStartOfDay());
        // 数据范围过滤
        List<Long> elderIds = dataScopeUtil.getAccessibleElderIds(LoginUserUtil.getUserId());
        if (elderIds != null) {
            if (elderIds.isEmpty()) {
                wrapper.in(FallRecord::getElderId, Collections.singletonList(-1L));
            } else {
                wrapper.in(FallRecord::getElderId, elderIds);
            }
        }
        return baseMapper.selectPage(page,wrapper);
    }

    @Override
    public Long add(FallRecordAddDTO dto) {
        // 归属校验：只能为本人服务对象新增跌倒记录
        dataScopeUtil.assertElderAccessible(dto.getElderId());
        FallRecord record = new FallRecord();
        record.setElderId(dto.getElderId());
        record.setElderName(dto.getElderName());
        record.setFallTime(dto.getFallTime());
        record.setLocation(dto.getLocation());
        record.setCause(dto.getCause());
        record.setInjuryPart(dto.getInjuryPart());
        record.setSeverity(dto.getSeverity());
        record.setRecoverStatus(dto.getRecoverStatus());
        record.setTreatment(dto.getTreatment());
        record.setHandler(dto.getHandler());
        save(record);
        reassess(record.getElderId());
        return record.getId();
    }

    @Override
    public Boolean update(FallRecordUpdateDTO dto) {
        FallRecord record = getById(dto.getId());
        Long old=record==null?null:record.getElderId();
        if(record==null){
            return false;
        }
        // 归属校验：原记录与目标老人都必须在当前用户数据范围内，防止「改到自己名下」
        dataScopeUtil.assertElderAccessible(record.getElderId());
        com.example.elderly.care.CareAccess.check(record.getAlertId()==null,"业务告警确认的跌倒记录须保留原始依据");
        dataScopeUtil.assertElderAccessible(dto.getElderId());
        record.setElderId(dto.getElderId());
        record.setElderName(dto.getElderName());
        record.setFallTime(dto.getFallTime());
        record.setLocation(dto.getLocation());
        record.setCause(dto.getCause());
        record.setInjuryPart(dto.getInjuryPart());
        record.setSeverity(dto.getSeverity());
        record.setRecoverStatus(dto.getRecoverStatus());
        record.setTreatment(dto.getTreatment());
        record.setHandler(dto.getHandler());
        boolean saved=updateById(record);
        if(saved){reassess(old);if(!java.util.Objects.equals(old,record.getElderId()))reassess(record.getElderId());}
        return saved;
    }

    @Override
    public Boolean removeByIdValid(Long id) {
        FallRecord record = getById(id);
        if(record==null){
            return false;
        }
        // 归属校验：非管理员只能删除本人服务对象的跌倒记录
        dataScopeUtil.assertElderAccessible(record.getElderId());
        com.example.elderly.care.CareAccess.check(record.getAlertId()==null,"业务告警确认的跌倒记录须保留原始依据");
        boolean removed=removeById(id);
        if(removed)reassess(record.getElderId());
        return removed;
    }
}
