package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.example.elderly.dto.intervention.*;
import com.example.elderly.entity.Intervention;
import com.example.elderly.mapper.InterventionMapper;
import com.example.elderly.common.InterventionStatusEnum;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.care.CareAccess;
import com.example.elderly.service.*;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
import static com.example.elderly.care.CareAccess.*;
import static com.example.elderly.common.InterventionStatusEnum.*;
import com.example.elderly.vo.PageVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class InterventionServiceImpl extends ServiceImpl<InterventionMapper, Intervention> implements InterventionService {
    private final JdbcTemplate db;
    private final CareAccess access;
    private final AdminAudit audit;
    private final InterventionProgress progress;

    private Intervention locked(Long id, InterventionStatusEnum... allowed) {
        var p = lambdaQuery().eq(Intervention::getId, id).last("FOR UPDATE").one();
        if (p == null) throw new BusinessException(404, "干预方案不存在");
        if (Arrays.stream(allowed).noneMatch(s -> s.getCode().equalsIgnoreCase(p.getStatus())))
            throw new BusinessException(409, "当前方案状态不允许此操作，请刷新后重试");
        return p;
    }

    @Override
    public Intervention lockOngoing(Long id) {
        return locked(id, ONGOING);
    }

    private void change(Intervention p, InterventionStatusEnum target, String action) {
        p.setStatus(target.getCode());
        p.setUpdateTime(LocalDateTime.now());
        state(updateById(p));
        log(p, action);
    }

    private void log(Intervention p, String action) {
        audit.record("干预方案", action, "方案 #" + p.getId() + " → " + p.getStatus());
    }

    // Reject group plans containing even one unrelated resident. Both numeric and
    // string IDs exist in legacy JSON arrays. Apply the same scope before pagination.
    private static final String EXPERT_SCOPE = "JSON_TYPE(associated_elders)='ARRAY' "
            + "AND JSON_LENGTH(associated_elders)>0 AND JSON_CONTAINS({0},associated_elders)";

    private String allowedResidents(CareAccess.Actor actor) {
        List<Object> ids = new ArrayList<>();
        for (Long elder : access.ids(actor)) {
            ids.add(elder);
            ids.add(elder.toString());
        }
        return com.alibaba.fastjson2.JSON.toJSONString(ids);
    }

    private void expertView(Intervention plan) {
        plan.setRecords(null);
        plan.setCompletedBy(null);
        plan.setTerminatedBy(null);
    }

    @Override
    public PageVO<Intervention> pageList(InterventionQueryDTO dto) {
        Page<Intervention> page = new Page<>(dto.getPage(), dto.getSize());
        var wrapper = Wrappers.lambdaQuery(Intervention.class);
        var actor = access.actor();
        if (!actor.admin()) wrapper.apply(EXPERT_SCOPE, allowedResidents(actor));
        if (StringUtils.hasText(dto.getKeyword())) {
            wrapper.and(w -> w.like(Intervention::getName, dto.getKeyword()).or().like(Intervention::getCode, dto.getKeyword()));
        }
        if (StringUtils.hasText(dto.getType())){
            // 干预类型在 seed 里是大写常量（FALL_PREVENTION…），统一归一化后再比较
            wrapper.eq(Intervention::getType, dto.getType().trim().toUpperCase());
        }
        if (StringUtils.hasText(dto.getStatus())){
            // 状态以 InterventionStatusEnum 的 code 为准（小写），兼容历史大写数据
            wrapper.eq(Intervention::getStatus, dto.getStatus().trim().toLowerCase());
        }
        if (StringUtils.hasText(dto.getPriority())){
            wrapper.eq(Intervention::getPriority, dto.getPriority().trim().toLowerCase());
        }
        IPage<Intervention> pageData = baseMapper.selectPage(page, wrapper.orderByDesc(Intervention::getId));
        PageVO<Intervention> vo = new PageVO<>();
        vo.setTotal(pageData.getTotal());
        if (!actor.admin()) pageData.getRecords().forEach(this::expertView);
        vo.setList(pageData.getRecords());
        return vo;
    }

    private void fill(Intervention p, InterventionSaveDTO dto) {
        check(dto.getStatus() == null || "draft".equalsIgnoreCase(dto.getStatus()), "请使用独立的状态操作");
        var ids = dto.getAssociatedElders();
        check(ids.stream().noneMatch(Objects::isNull) && ids.size() == new HashSet<>(ids).size(), "关联老人无效或重复");
        var actor = access.actor();
        if (!ids.isEmpty() && actor.admin()) {
            var params = String.join(",", Collections.nCopies(ids.size(), "?"));
            check(db.queryForObject("SELECT COUNT(*) FROM elder WHERE deleted=0 AND id IN (" + params + ")",
                    Integer.class, ids.toArray()) == ids.size(), "请核对老人档案");
        } else if (!actor.admin()) {
            check(!ids.isEmpty(), "请关联老人档案");
            allow(new HashSet<>(access.ids(actor)).containsAll(ids));
            p.setLeaderId(actor.id());
        }
        p.setName(dto.getName().trim());
        p.setType(dto.getType().trim().toUpperCase(Locale.ROOT));
        p.setPriority(dto.getPriority().trim().toLowerCase(Locale.ROOT));
        p.setLeader(actor.expert() ? actor.name() : dto.getLeader().trim());
        p.setTargetGroup(dto.getTargetGroup());
        p.setFrequency(dto.getFrequency().trim());
        p.setStartDate(dto.getStartDate());
        p.setEndDate(dto.getEndDate());
        p.setAssociatedElders(ids);
        p.setGoals(dto.getGoals());
        p.setMeasures(dto.getMeasures());
        p.setNotes(dto.getNotes());
        InterventionProgress.plan(p);
    }

    @Override
    @Transactional
    public Intervention addIntervention(InterventionSaveDTO dto) {
        var p = new Intervention();
        fill(p, dto);
        p.setCode("INTER-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        p.setStatus(DRAFT.getCode());
        p.setCurrentWeek(1);
        p.setProgress(0);
        p.setExecutedCount(0);
        p.setAbnormalCount(0);
        p.setCreateTime(LocalDateTime.now());
        p.setUpdateTime(p.getCreateTime());
        state(save(p));
        log(p, "INSERT");
        if (dto.isSubmitForReview()) submit(p);
        return p;
    }

    @Override
    @Transactional
    public Intervention updateIntervention(Long id, InterventionSaveDTO dto) {
        var p = locked(id, DRAFT);
        check(!dto.isSubmitForReview(), "编辑后请单独提交审核");
        fill(p, dto);
        change(p, DRAFT, "UPDATE");
        return p;
    }

    @Override
    @Transactional
    public void deleteIntervention(Long id) {
        var p = locked(id, DRAFT);
        check(db.queryForObject("SELECT COUNT(*) FROM intervention_record WHERE intervention_id=?", Long.class, id) == 0,
                "已有执行记录的方案不能删除");
        state(removeById(id));
        // Review history is retained against the original plan id.
        log(p, "DELETE");
    }

    private void submit(Intervention p) {
        check(p.getAssociatedElders() != null && !p.getAssociatedElders().isEmpty(), "请先关联老人档案");
        change(p, PENDING, "SUBMIT");
    }

    @Override
    @Transactional
    public void submitIntervention(Long id) {
        submit(locked(id, DRAFT));
    }

    @Override
    @Transactional
    public void auditIntervention(Long id, InterventionAuditDTO dto) {
        var p = locked(id, PENDING);
        var status = dto.getStatus().trim().toLowerCase(Locale.ROOT);
        check(Set.of("approved", "rejected").contains(status), "审核结果只能为通过或驳回");
        boolean approved = "approved".equals(status);
        String note = Objects.toString(dto.getReviewNote(), "").trim();
        check(approved || !note.isBlank(), "请填写驳回原因");
        check(note.length() <= 1000, "审核意见不能超过1000字");
        var actor = access.actor();
        db.update("""
                INSERT INTO intervention_review(intervention_id,status,review_note,reviewer_id,reviewer_name,reviewed_at)
                VALUES(?,?,?,?,?,NOW())
                """, id, status, note, actor.id(), actor.name());
        change(p, approved ? APPROVED : DRAFT, approved ? "APPROVE" : "REJECT");
    }

    @Override
    @Transactional
    public void startIntervention(Long id) {
        var p = locked(id, APPROVED);
        p.setActualStartTime(LocalDateTime.now());
        progress.refresh(p);
        change(p, ONGOING, "START");
    }

    @Override
    @Transactional
    public void pauseIntervention(Long id) {
        var p = lockOngoing(id);
        p.setPausedAt(LocalDateTime.now());
        change(p, PAUSED, "PAUSE");
    }

    private void closePause(Intervention p, LocalDateTime now) {
        if (p.getPausedAt() == null) return;
        if (p.getStartDate() != null && p.getEndDate() != null) {
            int days = InterventionProgress.pausedDays(p.getStartDate().toLocalDate(), p.getEndDate().toLocalDate(),
                    p.getPausedAt().toLocalDate(), now.toLocalDate());
            p.setPausedDays(Objects.requireNonNullElse(p.getPausedDays(), 0) + days);
        }
        p.setPausedAt(null);
        progress.refresh(p);
    }

    @Override
    @Transactional
    public void resumeIntervention(Long id) {
        var p = locked(id, PAUSED);
        closePause(p, LocalDateTime.now());
        change(p, ONGOING, "RESUME");
    }

    @Override
    @Transactional
    public void terminateIntervention(Long id, String reason) {
        var p = locked(id, APPROVED, ONGOING, PAUSED);
        p.setTerminatedAt(LocalDateTime.now());
        closePause(p, p.getTerminatedAt());
        p.setTerminationReason(reason.trim());
        p.setTerminatedBy(access.actor().id());
        change(p, TERMINATED, "TERMINATE");
    }

    @Override
    @Transactional
    public void completeIntervention(Long id, InterventionCompleteDTO dto) {
        var p = lockOngoing(id);
        progress.refresh(p);
        check(p.getExecutedCount() > 0, "至少需要一次实际执行才能完成方案");
        p.setRating(dto.getRating().intValueExact());
        p.setSummary(dto.getSummary().trim());
        p.setCompletedBy(access.actor().id());
        p.setCompletedAt(LocalDateTime.now());
        change(p, COMPLETED, "COMPLETE");
    }

    @Override
    public Intervention getDetailById(Long id) {
        var p = getById(id);
        if (p == null) throw new BusinessException(404, "干预方案不存在");
        var actor = access.actor();
        if (!actor.admin()) {
            allow(lambdaQuery().eq(Intervention::getId, id).apply(EXPERT_SCOPE, allowedResidents(actor)).exists());
            expertView(p);
            return p;
        }
        p.setReviews(db.query("""
                SELECT status,review_note,reviewer_id,reviewer_name,reviewed_at FROM intervention_review
                WHERE intervention_id=? ORDER BY id DESC
                """, (r, n) -> new Intervention.Review(r.getString(1), r.getString(2), r.getLong(3),
                r.getString(4), r.getObject(5, LocalDateTime.class)), id));
        return p;
    }
}
