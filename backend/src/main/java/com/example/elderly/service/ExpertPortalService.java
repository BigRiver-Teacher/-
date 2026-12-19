package com.example.elderly.service;

import com.example.elderly.entity.Expert;

import java.util.Map;

public interface ExpertPortalService {
    Expert currentExpert(Long userId);

    Map<String, Object> workbench(Expert expert);
}
