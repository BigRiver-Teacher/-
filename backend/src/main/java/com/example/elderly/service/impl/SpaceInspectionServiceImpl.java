package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.example.elderly.dto.space.SpaceInspectionSaveDTO;
import com.example.elderly.entity.Space;
import com.example.elderly.entity.SpaceInspection;
import com.example.elderly.mapper.SpaceInspectionMapper;
import com.example.elderly.mapper.SpaceMapper;
import com.example.elderly.service.SpaceInspectionService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.elderly.common.InspectionResult;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.service.InspectionFiles;
import org.springframework.web.multipart.MultipartFile;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class SpaceInspectionServiceImpl extends ServiceImpl<SpaceInspectionMapper, SpaceInspection> implements SpaceInspectionService {
    @jakarta.annotation.Resource
    private org.springframework.context.ApplicationEventPublisher careEvents;
    private void reassess(Long elder){
        if(careEvents!=null && elder!=null)careEvents.publishEvent(new com.example.elderly.care.CareChanged(elder));
    }


    private final SpaceMapper spaceMapper;
    private final InspectionFiles files;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Space addInspection(SpaceInspectionSaveDTO dto, List<MultipartFile> before, List<MultipartFile> after) {
        Space space = spaceMapper.selectOne(Wrappers.lambdaQuery(Space.class).eq(Space::getId, dto.getSpaceId()).last("FOR UPDATE"));
        files.access(dto.getSpaceId());
        if (dto.getRequestId() != null) {
            var old = getOne(Wrappers.lambdaQuery(SpaceInspection.class).eq(SpaceInspection::getSpaceId,dto.getSpaceId())
                .eq(SpaceInspection::getRequestId,dto.getRequestId()));
            if (old != null) {
                if (!old.getResult().equals(InspectionResult.require(dto.getResult()))) throw new BusinessException(409,"检查已提交，请刷新");
                files.add(old.getId(),"BEFORE",before);
                files.add(old.getId(),"AFTER",after);
                return space;
            }
        }
        LocalDate inspectDate = dto.getDate() != null ? dto.getDate() : LocalDate.now();
        SpaceInspection entity = new SpaceInspection();
        entity.setSpaceId(dto.getSpaceId());
        entity.setResidentId(space.getElderId());
        entity.setDate(inspectDate);
        entity.setRequestId(dto.getRequestId());
        entity.setResult(InspectionResult.require(dto.getResult()));
        entity.setInspector(dto.getInspector());
        entity.setType(dto.getType());
        entity.setIssue(dto.getIssue());
        entity.setRepairStatus(dto.getRepairStatus());
        entity.setDeadline(dto.getDeadline());
        entity.setCreateTime(LocalDateTime.now());
        if (!save(entity)) throw new BusinessException(500,"保存检查失败");
        files.add(entity.getId(),"BEFORE",before);
        files.add(entity.getId(),"AFTER",after);
        var latest = getOne(Wrappers.lambdaQuery(SpaceInspection.class).eq(SpaceInspection::getSpaceId, dto.getSpaceId())
            .orderByDesc(SpaceInspection::getDate, SpaceInspection::getCreateTime, SpaceInspection::getId).last("LIMIT 1"));
        space.setLastInspection(latest.getDate().atStartOfDay());
        space.setLastInspectionResult(latest.getResult());
        space.setNextInspection(latest.getDate().plusMonths(1).atStartOfDay());
        space.setSafetyRating(InspectionResult.parse(latest.getResult()).rating);
        if (spaceMapper.updateById(space) != 1) throw new BusinessException(409,"空间已发生变化");
        reassess(space.getElderId());
        return space;
    }

    @Override
    public List<SpaceInspection> listBySpaceId(Long spaceId) {
        var entries = list(Wrappers.lambdaQuery(SpaceInspection.class)
                .eq(SpaceInspection::getSpaceId, spaceId)
                .orderByDesc(SpaceInspection::getDate, SpaceInspection::getCreateTime, SpaceInspection::getId));
        files.attach(spaceId, entries);
        return entries;
    }
}
