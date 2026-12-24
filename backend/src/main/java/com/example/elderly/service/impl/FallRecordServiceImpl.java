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

    private com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<FallRecord> filters(FallRecordQueryDTO dto) {
        var conditions=new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<FallRecord>();
        var wrapper = conditions.lambda();
        wrapper.eq(StringUtils.hasText(dto.getCause()),FallRecord::getCause,dto.getCause());
        wrapper.eq(dto.getElderId() != null, FallRecord::getElderId, dto.getElderId())
                ;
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
        return conditions;
    }

    @Override
    public java.util.Map<String,Object> stats(FallRecordQueryDTO dto) {
        var aggregate=filters(dto).select("""
            COUNT(*) AS total,
            COUNT(IF(fall_time BETWEEN NOW()-INTERVAL 30 DAY AND NOW(),1,NULL)) AS recent,
            COUNT(IF(severity IN ('MODERATE','SEVERE','MID','HEAVY'),1,NULL)) AS highRisk,
            ROUND(AVG(IF(recover_status='RECOVERED' AND recovery_date BETWEEN DATE(fall_time) AND CURRENT_DATE,DATEDIFF(recovery_date,fall_time),NULL)),1) AS averageDays
            """);
        var values = new java.util.LinkedHashMap<String,Object>(baseMapper.selectMaps(aggregate).get(0));
        var unassessed = new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<FallRecord>()
            .isNull("severity").eq("is_deleted", 0);
        if (dto.getElderId()!=null) unassessed.eq("elder_id",dto.getElderId());
        if (StringUtils.hasText(dto.getCause())) unassessed.eq("cause",dto.getCause());
        if (StringUtils.hasText(dto.getElderName())) unassessed.like("elder_name",dto.getElderName());
        if (dto.getStartFallTime()!=null) unassessed.ge("fall_time",dto.getStartFallTime());
        if (dto.getEndFallTime()!=null) unassessed.lt("fall_time",dto.getEndFallTime().toLocalDate().plusDays(1).atStartOfDay());
        List<Long> accessible = dataScopeUtil.getAccessibleElderIds(LoginUserUtil.getUserId());
        if (accessible!=null) unassessed.in("elder_id",accessible.isEmpty()?Collections.singletonList(-1L):accessible);
        values.put("unassessed", baseMapper.selectCount(unassessed));
        return values;
    }

    @Override
    public IPage<FallRecord> pageList(FallRecordQueryDTO dto) {
        Page<FallRecord> page = new Page<>(dto.getPage(), dto.getSize());
        var wrapper=filters(dto).lambda();
        return baseMapper.selectPage(page,wrapper.orderByDesc(FallRecord::getFallTime).orderByDesc(FallRecord::getId));
    }

    @Override
    public Long add(FallRecordAddDTO dto) {
        // 归属校验：只能为本人服务对象新增跌倒记录
        String elderName = dataScopeUtil.requireElderName(dto.getElderId());
        FallRecord record = new FallRecord();
        record.setElderId(dto.getElderId());
        record.setElderName(elderName);
        record.setFallTime(dto.getFallTime());
        record.setLocation(dto.getLocation());
        record.setCause(dto.getCause());
        record.setInjuryPart(dto.getInjuryPart());
        record.setSeverity(dto.getSeverity());
        record.setRecoverStatus(dto.getRecoverStatus());
        setRecoveryDate(record, dto.getRecoveryDate());
        record.setTreatment(dto.getTreatment());
        record.setHandler(dto.getHandler());
        save(record);
        reassess(record.getElderId());
        return record.getId();
    }

    @Override
    public Boolean update(FallRecordUpdateDTO dto) {
        FallRecord record = getById(dto.getId());
        if (record == null) return false;
        dataScopeUtil.assertElderAccessible(record.getElderId());
        com.example.elderly.care.CareAccess.check(record.getAlertId()==null,"业务告警确认的跌倒记录须保留原始依据");
        if (dto.getElderId() != null && !dto.getElderId().equals(record.getElderId())) {
            throw new com.example.elderly.common.exception.BusinessException(400, "编辑不能变更所属老人");
        }
        record.setElderName(dataScopeUtil.requireElderName(record.getElderId()));
        record.setFallTime(dto.getFallTime());
        record.setLocation(dto.getLocation());
        record.setCause(dto.getCause());
        record.setInjuryPart(dto.getInjuryPart());
        record.setSeverity(dto.getSeverity());
        record.setRecoverStatus(dto.getRecoverStatus());
        var date = dto.isRecoveryDateProvided() ? dto.getRecoveryDate()
                : "RECOVERED".equalsIgnoreCase(record.getRecoverStatus()) ? record.getRecoveryDate() : null;
        setRecoveryDate(record, date);
        record.setTreatment(dto.getTreatment());
        record.setHandler(dto.getHandler());
        boolean saved=updateById(record);
        if (saved) reassess(record.getElderId());
        return saved;
    }

    private void setRecoveryDate(FallRecord record, java.time.LocalDate recovered) {
        if(recovered!=null && (record.getFallTime()==null || recovered.isBefore(record.getFallTime().toLocalDate())
                || recovered.isAfter(java.time.LocalDate.now()) || !"RECOVERED".equalsIgnoreCase(record.getRecoverStatus())))
            throw new com.example.elderly.common.exception.BusinessException(400,"恢复日期须在跌倒当日至今天之间，且状态为已恢复");
        record.setRecoveryDate(recovered);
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
