package com.example.elderly.service;

import com.example.elderly.dto.caregiver.CaregiverScheduleApplyDTO;
import com.example.elderly.dto.caregiver.CaregiverScheduleReviewDTO;
import com.example.elderly.entity.Caregiver;
import com.example.elderly.entity.CaregiverScheduleApply;

import java.util.List;

public interface CaregiverScheduleApplyService {
    Caregiver currentCaregiver(Long userId);
    Long apply(Caregiver caregiver, CaregiverScheduleApplyDTO dto);
    List<CaregiverScheduleApply> mine(Caregiver caregiver);
    List<CaregiverScheduleApply> all(Caregiver supervisor);
    void review(Long reviewerId, Caregiver supervisor, Long id, CaregiverScheduleReviewDTO dto);
}
