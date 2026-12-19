package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.dto.caregiver.CaregiverScheduleApplyDTO;
import com.example.elderly.dto.caregiver.CaregiverScheduleReviewDTO;
import com.example.elderly.entity.Caregiver;
import com.example.elderly.entity.CaregiverScheduleApply;
import com.example.elderly.entity.User;
import com.example.elderly.mapper.CareGiverMapper;
import com.example.elderly.mapper.CaregiverScheduleApplyMapper;
import com.example.elderly.mapper.UserMapper;
import com.example.elderly.service.CaregiverScheduleApplyService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class CaregiverScheduleApplyServiceImpl implements CaregiverScheduleApplyService {
    private final CaregiverScheduleApplyMapper applyMapper;
    private final CareGiverMapper caregiverMapper;
    private final UserMapper userMapper;
    private final NotificationHelper notificationHelper;

    @Override
    public Caregiver currentCaregiver(Long userId) {
        return caregiverMapper.selectOne(new LambdaQueryWrapper<Caregiver>()
                .eq(Caregiver::getUserId, userId).last("LIMIT 1"));
    }

    @Override
    public Long apply(Caregiver caregiver, CaregiverScheduleApplyDTO dto) {
        CaregiverScheduleApply apply = new CaregiverScheduleApply();
        apply.setCaregiverId(caregiver.getId());
        apply.setCaregiverName(caregiver.getName());
        apply.setCommunity(caregiver.getCommunity());
        apply.setApplyType(dto.getApplyType());
        apply.setStartTime(dto.getStartTime());
        apply.setEndTime(dto.getEndTime());
        apply.setReason(dto.getReason());
        apply.setStatus("PENDING");
        apply.setCreateTime(LocalDateTime.now());
        apply.setIsDeleted(0);
        applyMapper.insert(apply);
        return apply.getId();
    }

    @Override
    public List<CaregiverScheduleApply> mine(Caregiver caregiver) {
        return applyMapper.selectList(new LambdaQueryWrapper<CaregiverScheduleApply>()
                .eq(CaregiverScheduleApply::getCaregiverId, caregiver.getId())
                .eq(CaregiverScheduleApply::getIsDeleted, 0)
                .orderByDesc(CaregiverScheduleApply::getCreateTime));
    }

    @Override
    public List<CaregiverScheduleApply> all(Caregiver supervisor) {
        if (!StringUtils.hasText(supervisor.getCommunity())) return List.of();
        return applyMapper.selectList(new LambdaQueryWrapper<CaregiverScheduleApply>()
                .eq(CaregiverScheduleApply::getIsDeleted, 0)
                .eq(StringUtils.hasText(supervisor.getCommunity()), CaregiverScheduleApply::getCommunity, supervisor.getCommunity())
                .orderByDesc(CaregiverScheduleApply::getCreateTime));
    }

    @Override
    @Transactional
    public void review(Long reviewerId, Caregiver supervisor, Long id, CaregiverScheduleReviewDTO dto) {
        User reviewer = userMapper.selectById(reviewerId);
        CaregiverScheduleApply apply = applyMapper.selectById(id);
        if (apply == null) throw new BusinessException(404, "申请不存在");
        if (!StringUtils.hasText(supervisor.getCommunity())) throw new BusinessException(403,"主管未绑定社区");
        SupervisorCommunityRules.requireCommunityAccess(
                supervisor.getCommunity(), apply.getCommunity(), "无权审批本社区以外的申请");
        if (!("APPROVED".equals(dto.getStatus()) || "REJECTED".equals(dto.getStatus())))
            throw new BusinessException(400,"无效审批状态");
        apply.setStatus(dto.getStatus());
        apply.setReviewerId(reviewerId);
        apply.setReviewerName(reviewer != null ? reviewer.getRealName() : "");
        apply.setReviewComment(dto.getComment());
        apply.setReviewTime(LocalDateTime.now());
        if (applyMapper.update(apply, new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<CaregiverScheduleApply>()
                .eq("id",id).eq("status","PENDING").eq("is_deleted",0)) != 1)
            throw new BusinessException(409,"申请已处理，请刷新");
        if (apply.getCaregiverId() != null) {
            Caregiver applicant = caregiverMapper.selectById(apply.getCaregiverId());
            if (applicant != null && applicant.getUserId() != null) {
                String typeText = "LEAVE".equals(apply.getApplyType()) ? "请假" : "换班";
                String statusText = "APPROVED".equals(dto.getStatus()) ? "已通过" : "已驳回";
                notificationHelper.notify(applicant.getUserId(), "请假审批结果",
                        "您的" + typeText + "申请" + statusText, "SYSTEM", "/caregiver/workbench");
            }
        }
    }
}
