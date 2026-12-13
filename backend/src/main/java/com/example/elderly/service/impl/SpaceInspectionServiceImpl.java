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

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class SpaceInspectionServiceImpl extends ServiceImpl<SpaceInspectionMapper, SpaceInspection> implements SpaceInspectionService {

    private final SpaceMapper spaceMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addInspection(SpaceInspectionSaveDTO dto) {
        LocalDate inspectDate = dto.getDate() != null ? dto.getDate() : LocalDate.now();
        SpaceInspection entity = new SpaceInspection();
        entity.setSpaceId(dto.getSpaceId());
        entity.setDate(inspectDate);
        entity.setResult(dto.getResult());
        entity.setInspector(dto.getInspector());
        entity.setType(dto.getType());
        entity.setIssue(dto.getIssue());
        entity.setRepairStatus(dto.getRepairStatus());
        entity.setDeadline(dto.getDeadline());
        entity.setCreateTime(LocalDateTime.now());
        save(entity);

        // 回写空间的「最近检查/结果/下次检查」等字段，保证列表与巡检记录一致
        Space space = spaceMapper.selectById(dto.getSpaceId());
        if (space != null) {
            space.setLastInspection(inspectDate.atStartOfDay());
            space.setLastInspectionResult(dto.getResult());
            space.setNextInspection(inspectDate.plusMonths(1).atStartOfDay());
            if ("FAIL".equalsIgnoreCase(dto.getResult())) {
                space.setSafetyRating("C");
            } else if ("PASS".equalsIgnoreCase(dto.getResult()) && space.getSafetyRating() == null) {
                space.setSafetyRating("A");
            }
            spaceMapper.updateById(space);
        }
    }

    @Override
    public List<SpaceInspection> listBySpaceId(Long spaceId) {
        return list(Wrappers.lambdaQuery(SpaceInspection.class)
                .eq(SpaceInspection::getSpaceId, spaceId)
                .orderByDesc(SpaceInspection::getDate));
    }
}
