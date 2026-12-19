package com.example.elderly.service;

import com.example.elderly.entity.Elder;

import java.util.Map;

public interface SosService {
    Elder currentElder(Long userId);
    Map<String, Object> trigger(Elder elder, Long familyUserId, String location);
}
