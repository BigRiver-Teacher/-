package com.example.elderly.service;

import com.example.elderly.entity.Elder;

import java.util.List;
import java.util.Map;

public interface ElderPortalService {
    Elder currentElder(Long userId);
    Map<String, Object> profile(Elder elder);
    Map<String, Object> health(Elder elder);
    Map<String, Object> relations(Elder elder);
    Map<String, Object> reminders(Elder elder);
    void rate(Elder elder, Long conversationId, Integer rating, String feedback);
    List<Map<String, Object>> experts();
}
