package com.example.elderly.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.example.elderly.dto.intervention.*;
import com.example.elderly.entity.Intervention;
import com.example.elderly.vo.PageVO;

public interface InterventionService extends IService<Intervention> {
    PageVO<Intervention> pageList(InterventionQueryDTO dto);
    Intervention addIntervention(InterventionSaveDTO dto);
    Intervention updateIntervention(Long id, InterventionSaveDTO dto);
    void deleteIntervention(Long id);
    void submitIntervention(Long id);
    void auditIntervention(Long id, InterventionAuditDTO dto);
    void startIntervention(Long id);
    void pauseIntervention(Long id);
    void resumeIntervention(Long id);
    void terminateIntervention(Long id, String reason);
    void completeIntervention(Long id, InterventionCompleteDTO dto);
    Intervention getDetailById(Long id);
    Intervention lockOngoing(Long id);
}
