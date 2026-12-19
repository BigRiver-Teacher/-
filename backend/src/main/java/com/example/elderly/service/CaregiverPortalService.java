package com.example.elderly.service;

import com.example.elderly.entity.Caregiver;
import com.example.elderly.entity.CaregiverSchedule;
import com.example.elderly.entity.Elder;
import com.example.elderly.entity.ScheduleTask;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public interface CaregiverPortalService {
    Caregiver currentCaregiver(Long userId);
    List<CaregiverSchedule> schedule(Long caregiverId, LocalDate start, LocalDate end);
    Map<String, Object> workbench(Long userId, Caregiver caregiver);
    List<Elder> elders(Long userId);
    List<ScheduleTask> tasks(Long userId);
}
