package com.example.elderly.service;

import com.example.elderly.dto.Expert.ExpertScheduleApplyDTO;
import com.example.elderly.dto.Expert.ExpertScheduleReviewDTO;
import com.example.elderly.entity.Expert;
import com.example.elderly.entity.ExpertScheduleApply;

import java.util.List;

public interface ExpertScheduleApplyService {
    Expert currentExpert(Long userId);
    Long apply(Expert expert, ExpertScheduleApplyDTO dto);
    List<ExpertScheduleApply> mine(Expert expert);
    List<ExpertScheduleApply> all();
    void review(Long reviewerId, Long id, ExpertScheduleReviewDTO dto);
}
