package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.example.elderly.dto.space.SpaceQueryDTO;
import com.example.elderly.dto.space.SpaceSaveDTO;
import com.example.elderly.entity.Space;
import com.example.elderly.entity.SpaceInspection;
import com.example.elderly.mapper.SpaceInspectionMapper;
import com.example.elderly.mapper.SpaceMapper;
import com.example.elderly.service.SpaceService;
import com.example.elderly.vo.PageVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class SpaceServiceImpl extends ServiceImpl<SpaceMapper, Space> implements SpaceService {
    private final com.example.elderly.service.AdminAudit audit;
    @jakarta.annotation.Resource
    private org.springframework.context.ApplicationEventPublisher careEvents;
    private void reassess(Long elder){
        if(careEvents!=null && elder!=null)careEvents.publishEvent(new com.example.elderly.care.CareChanged(elder));
    }

    private final SpaceInspectionMapper inspectionMapper;
    private final com.example.elderly.service.InspectionFiles files;
    private final com.example.elderly.util.DataScopeUtil scope;

    @Override
    public PageVO<Space> pageList(SpaceQueryDTO dto) {
        Page<Space> page = new Page<>(dto.getPage(), dto.getSize());
        var wrapper = Wrappers.lambdaQuery(Space.class);
        var ids = scope.getAccessibleElderIds(com.example.elderly.util.LoginUserUtil.getUserId());
        if (ids != null) wrapper.in(Space::getElderId, ids.isEmpty() ? List.of(-1L) : ids);
        if (StringUtils.hasText(dto.getKeyword())) {
            wrapper.and(w -> w.like(Space::getName, dto.getKeyword()).or().like(Space::getCode, dto.getKeyword()));
        }
        // 楼栋/楼层：库里是「A栋」「3层」这种字符串，精确匹配
        if (StringUtils.hasText(dto.getBuilding())) {
            wrapper.eq(Space::getBuilding, dto.getBuilding().trim());
        }
        if (StringUtils.hasText(dto.getFloor())) {
            wrapper.eq(Space::getFloor, dto.getFloor().trim());
        }
        if (StringUtils.hasText(dto.getElderName())) {
            wrapper.like(Space::getElderName, dto.getElderName().trim());
        }
        if (StringUtils.hasText(dto.getOccupancyStatus())) {
            wrapper.eq(Space::getOccupancyStatus, dto.getOccupancyStatus());
        }
        if (StringUtils.hasText(dto.getSafetyRating())) {
            // 筛选与详情都以同一条最新巡检为准，兼容历史汇总列未回写的空间。
            wrapper.apply("""
                COALESCE((SELECT CASE UPPER(TRIM(i.result))
                    WHEN 'PASS' THEN 'A' WHEN '合格' THEN 'A' WHEN 'QUALIFIED' THEN 'A'
                    WHEN 'NEED_FIX' THEN 'B' WHEN '需整改' THEN 'B' WHEN 'NEED_RECTIFY' THEN 'B'
                    WHEN 'FAIL' THEN 'C' WHEN '不合格' THEN 'C' WHEN 'UNQUALIFIED' THEN 'C'
                    ELSE '待评估' END FROM space_inspection i WHERE i.space_id=space.id
                    ORDER BY i.date DESC,i.create_time DESC,i.id DESC LIMIT 1),NULLIF(safety_rating,''),'待评估')={0}
                """,dto.getSafetyRating());
        }
        IPage<Space> pageData = baseMapper.selectPage(page, wrapper.orderByDesc(Space::getId));
        List<Space> records = pageData.getRecords();
        // 列表的「最近检查/结果」以巡检记录为准，避免冗余字段回写失败后一直显示为空
        applyLatestInspection(records);
        PageVO<Space> vo = new PageVO<>();
        vo.setTotal(pageData.getTotal());
        vo.setList(records);
        return vo;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveOrUpdateSpace(SpaceSaveDTO dto) {
        Space prior=dto.getId()==null?null:lambdaQuery().eq(Space::getId,dto.getId()).last("FOR UPDATE").one();
        if(dto.getId()!=null && prior==null) throw new com.example.elderly.common.exception.BusinessException(404,"空间档案不存在");
        Space entity = new Space();
        entity.setId(dto.getId());
        entity.setName(dto.getName());
        entity.setBuilding(dto.getBuilding());
        entity.setFloor(dto.getFloor());
        entity.setLayout(dto.getLayout());
        entity.setArea(dto.getArea());
        entity.setOccupancyStatus(dto.getOccupancyStatus());
        // 表单里选了老人要一起落库，否则新增/编辑后「入住老人」会丢
        entity.setElderName(dto.getElderName());
        entity.setElderId(dto.getElderId());
        if (dto.getId() != null && dto.getElderId() == null && !"vacant".equalsIgnoreCase(dto.getOccupancyStatus())) {
            Space old = getById(dto.getId());
            if (old != null && Objects.equals(old.getElderName(),dto.getElderName())) entity.setElderId(old.getElderId());
        }
        entity.setMoveInDate(dto.getMoveInDate());
        entity.setFacilities(dto.getFacilities());
        entity.setRisks(dto.getRisks());
        entity.setStatus(dto.getStatus());
        if (entity.getId() == null) entity.setSafetyRating("待评估");
        entity.setNextInspection(dto.getNextInspection());
        entity.setRemark(dto.getRemark());
        // 编号优先用前端生成的「A-101」样式，没传再兜底
        if (StringUtils.hasText(dto.getCode())) {
            entity.setCode(dto.getCode().trim());
        } else if (dto.getId() == null) {
            entity.setCode("SPACE-" + System.currentTimeMillis());
        }
        if (dto.getId() == null) {
            entity.setCreateTime(LocalDateTime.now());
        }
        entity.setUpdateTime(LocalDateTime.now());
        com.example.elderly.care.CareAccess.state(saveOrUpdate(entity));
        boolean changed = prior!=null && !Objects.equals(prior.getElderId(), entity.getElderId());
        audit.record("空间档案",prior==null?"INSERT":changed?"RESIDENT":"UPDATE","空间 #"+entity.getId()
                +(changed?" 档案 #"+prior.getElderId()+" → #"+entity.getElderId():""));
        if(prior!=null&&!Objects.equals(prior.getElderId(),entity.getElderId()))reassess(prior.getElderId());
        reassess(entity.getElderId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteSpace(Long id) {
        Space prior=getById(id);
        files.cleanup(id);
        inspectionMapper.delete(Wrappers.lambdaQuery(SpaceInspection.class).eq(SpaceInspection::getSpaceId, id));
        com.example.elderly.care.CareAccess.state(removeById(id));
        audit.record("空间档案","DELETE","空间 #"+id);
        if(prior!=null)reassess(prior.getElderId());
    }

    @Override
    public Space getDetailById(Long id) {
        Space space = getById(id);
        if (space != null) {
            applyLatestInspection(Collections.singletonList(space));
        }
        return space;
    }

    /**
     * 用 space_inspection 的最新一条记录覆盖空间汇总字段。
     * 冗余字段依赖提交时回写，一旦回写失败或历史数据本身不一致，
     * 界面就会出现「有巡检记录但最近检查/结果为空」。
     */
    private void applyLatestInspection(List<Space> spaces) {
        if (spaces == null || spaces.isEmpty()) return;
        List<Long> ids = spaces.stream()
                .map(Space::getId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (ids.isEmpty()) return;

        List<SpaceInspection> latest = inspectionMapper.selectList(
                Wrappers.lambdaQuery(SpaceInspection.class)
                        .in(SpaceInspection::getSpaceId, ids)
                        .orderByDesc(
                                SpaceInspection::getDate,
                                SpaceInspection::getCreateTime,
                                SpaceInspection::getId));
        Map<Long, SpaceInspection> bySpace = new HashMap<>();
        for (SpaceInspection record : latest) {
            bySpace.putIfAbsent(record.getSpaceId(), record);
        }
        for (Space space : spaces) {
            SpaceInspection record = bySpace.get(space.getId());
            if (record == null) continue;
            if (record.getDate() != null) {
                space.setLastInspection(record.getDate().atStartOfDay());
            }
            space.setLastInspectionResult(record.getResult());
            space.setSafetyRating(com.example.elderly.common.InspectionResult.parse(record.getResult()).rating);
        }
    }
}
