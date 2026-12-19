package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.dto.Expert.ExpertScheduleApplyDTO;
import com.example.elderly.dto.Expert.ExpertScheduleReviewDTO;
import com.example.elderly.entity.Expert;
import com.example.elderly.entity.ExpertScheduleApply;
import com.example.elderly.entity.User;
import com.example.elderly.mapper.ExpertMapper;
import com.example.elderly.mapper.ExpertScheduleApplyMapper;
import com.example.elderly.mapper.UserMapper;
import com.example.elderly.service.ExpertScheduleApplyService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ExpertScheduleApplyServiceImpl implements ExpertScheduleApplyService {
    private final ExpertScheduleApplyMapper applyMapper;
    private final ExpertMapper expertMapper;
    private final UserMapper userMapper;
    private final NotificationHelper notificationHelper;

    @Override
    public Expert currentExpert(Long userId) {
        return expertMapper.selectOne(new LambdaQueryWrapper<Expert>()
                .eq(Expert::getUserId, userId).last("LIMIT 1"));
    }

    @Override
    public Long apply(Expert expert, ExpertScheduleApplyDTO dto) {
        ExpertScheduleApply apply = new ExpertScheduleApply();
        apply.setExpertId(expert.getId());
        apply.setExpertName(expert.getName());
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
    public List<ExpertScheduleApply> mine(Expert expert) {
        return applyMapper.selectList(new LambdaQueryWrapper<ExpertScheduleApply>()
                .eq(ExpertScheduleApply::getExpertId, expert.getId())
                .eq(ExpertScheduleApply::getIsDeleted, 0)
                .orderByDesc(ExpertScheduleApply::getCreateTime));
    }

    @Override
    public List<ExpertScheduleApply> all() {
        return applyMapper.selectList(new LambdaQueryWrapper<ExpertScheduleApply>()
                .eq(ExpertScheduleApply::getIsDeleted, 0)
                .orderByDesc(ExpertScheduleApply::getCreateTime));
    }

    @Override
    @Transactional
    public void review(Long reviewerId, Long id, ExpertScheduleReviewDTO dto) {
        User reviewer = userMapper.selectById(reviewerId);
        ExpertScheduleApply apply = applyMapper.selectById(id);
        if (apply == null) throw new BusinessException(404, "申请不存在");
        if (!("APPROVED".equals(dto.getStatus()) || "REJECTED".equals(dto.getStatus())))
            throw new BusinessException(400,"无效审批状态");
        apply.setStatus(dto.getStatus());
        apply.setReviewerId(reviewerId);
        apply.setReviewerName(reviewer != null ? reviewer.getRealName() : "");
        apply.setReviewComment(dto.getComment());
        apply.setReviewTime(LocalDateTime.now());
        if (applyMapper.update(apply, new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<ExpertScheduleApply>()
                .eq("id",id).eq("status","PENDING").eq("is_deleted",0)) != 1)
            throw new BusinessException(409,"申请已处理，请刷新");
        if (apply.getExpertId() != null) {
            Expert applicant = expertMapper.selectById(apply.getExpertId());
            if (applicant != null && applicant.getUserId() != null) {
                String typeText = "LEAVE".equals(apply.getApplyType()) ? "请假" : "换班";
                String statusText = "APPROVED".equals(dto.getStatus()) ? "已通过" : "已驳回";
                notificationHelper.notify(applicant.getUserId(), "请假审批结果",
                        "您的" + typeText + "申请" + statusText, "SYSTEM", "/expert/schedule");
            }
        }
    }
}
