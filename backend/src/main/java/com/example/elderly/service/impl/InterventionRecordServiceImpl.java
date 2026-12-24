package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.example.elderly.dto.intervention.InterventionRecordSaveDTO;
import com.example.elderly.entity.InterventionRecord;
import com.example.elderly.service.*;
import com.example.elderly.care.CareAccess;
import com.example.elderly.common.exception.BusinessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;
import java.util.*;
import static com.example.elderly.care.CareAccess.*;
import com.example.elderly.mapper.InterventionRecordMapper;
import com.example.elderly.vo.PageVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor

public class InterventionRecordServiceImpl extends ServiceImpl<InterventionRecordMapper, InterventionRecord> implements InterventionRecordService {
    private final InterventionService plans;
    private final InterventionProgress progress;
    private final PrivateFiles files;
    private final AdminAudit audit;
    private final JdbcTemplate db;
    private final CareAccess access;

    @Override
    @Transactional
    public Long saveRecord(Long id, InterventionRecordSaveDTO dto, List<MultipartFile> uploads) {
        var p = plans.lockOngoing(dto.getInterventionId());
        var r = id == null ? new InterventionRecord() : getById(id);
        if (r == null || id != null && !p.getId().equals(r.getInterventionId()))
            throw new BusinessException(404, "执行记录不属于该方案");
        check(p.getAssociatedElders() != null && p.getAssociatedElders().stream()
                .anyMatch(v -> String.valueOf(dto.getElderId()).equals(String.valueOf(v))), "老人不属于当前方案");
        check(id == null || dto.getElderId().equals(r.getElderId()), "不能变更执行记录的老人归属");
        String status = dto.getStatus().trim().toUpperCase(Locale.ROOT);
        check(Set.of("NORMAL", "PARTIAL", "ABNORMAL", "SKIPPED").contains(status), "执行状态无效");
        check(dto.getExecuteDate().getYear() >= 1000, "执行日期无效");
        check(!dto.getExecuteDate().isAfter(LocalDateTime.now()), "执行时间不能晚于当前时间");
        check(dto.getExecutor().length() <= 100, "执行人不能超过100字");
        if (id == null) {
            var names = db.queryForList("SELECT name FROM elder WHERE id=? AND deleted=0", String.class, dto.getElderId());
            check(!names.isEmpty(), "老人档案不存在");
            r.setInterventionId(p.getId());
            r.setElderId(dto.getElderId());
            r.setElderName(names.get(0));
            r.setCreateTime(LocalDateTime.now());
        }
        r.setExecutor(dto.getExecutor().trim());
        r.setStatus(status);
        r.setRating(dto.getRating().intValueExact());
        r.setNote(Objects.toString(dto.getNote(), ""));
        r.setExecuteDate(dto.getExecuteDate());
        if (id == null) state(save(r));
        var old = r.getAttachments() == null ? List.<String>of() : r.getAttachments();
        var next = new ArrayList<>(dto.getAttachments() == null ? old : dto.getAttachments());
        check(old.containsAll(next) && new HashSet<>(next).size() == next.size(), "附件不属于当前记录或重复");
        if (uploads == null) uploads = List.of();
        check(next.size() + uploads.size() <= 5, "每条记录最多 5 个附件");
        for (var file : uploads) {
            var stored = files.storeIntervention(r.getId(), file);
            check(next.stream().noneMatch(a -> a.startsWith(stored.key() + ":")), "请勿重复上传相同文件");
            next.add(stored.key() + ":" + stored.name());
        }
        for (String entry : old) {
            if (entry.matches("[a-f0-9]{64}:.+") && next.stream().noneMatch(a -> a.startsWith(entry.substring(0, 65))))
                files.removeAfterCommit("intervention/" + r.getId(), entry.substring(0, 64));
        }
        r.setAttachments(next);
        state(updateById(r));
        progress.refresh(p);
        p.setUpdateTime(LocalDateTime.now());
        state(plans.updateById(p));
        audit.record("干预方案", id == null ? "RECORD_ADD" : "RECORD_EDIT", "方案 #" + p.getId() + " 执行记录 #" + r.getId());
        return r.getId();
    }

    @Override
    public ResponseEntity<byte[]> download(Long id, String key) {
        allow(access.actor().admin());
        var record = getById(id);
        if (record == null || record.getAttachments() == null || !key.matches("[a-f0-9]{64}")
                || plans.getById(record.getInterventionId()) == null) throw new BusinessException(404, "附件不存在");
        var entry = record.getAttachments().stream().filter(a -> a.startsWith(key + ":")).findFirst()
                .orElseThrow(() -> new BusinessException(404, "附件不属于该执行记录"));
        return files.read("intervention/" + id, key, PrivateFiles.communityType(entry.substring(65)));
    }

    @Override
    public PageVO<InterventionRecord> listByInterventionId(Long interventionId, Integer page, Integer size) {
        var actor = access.actor();
        var scopedPlan = actor.admin() ? null : plans.getDetailById(interventionId);
        Page<InterventionRecord> pageObj = new Page<>(page, size);
        LambdaQueryWrapper<InterventionRecord> wrapper = Wrappers.lambdaQuery(InterventionRecord.class)
                .eq(InterventionRecord::getInterventionId, interventionId)
                .orderByDesc(InterventionRecord::getExecuteDate).orderByDesc(InterventionRecord::getId);
        if (scopedPlan != null) wrapper.in(InterventionRecord::getElderId, scopedPlan.getAssociatedElders());
        IPage<InterventionRecord> pageData = baseMapper.selectPage(pageObj, wrapper);
        PageVO<InterventionRecord> vo = new PageVO<>();
        vo.setTotal(pageData.getTotal());
        if (!actor.admin()) {
            pageData.getRecords().forEach(r -> r.setAttachments(null));
        }
        vo.setList(pageData.getRecords());
        return vo;
    }
}
