package com.example.elderly.service;

import com.example.elderly.entity.Caregiver;
import com.example.elderly.entity.CaregiverSchedule;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public interface SupervisorPortalService {
    Caregiver currentCaregiver(Long userId);
    List<Map<String, Object>> team(Caregiver supervisor);
    List<CaregiverSchedule> schedule(Caregiver supervisor, LocalDate start, LocalDate end);
    Long saveSchedule(Caregiver supervisor, CaregiverSchedule request);
    void deleteSchedule(Caregiver supervisor, Long scheduleId);
}
