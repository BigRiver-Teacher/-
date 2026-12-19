package com.example.elderly.service.impl;

import com.example.elderly.common.exception.BusinessException;
import org.springframework.util.StringUtils;

final class SupervisorCommunityRules {

    private SupervisorCommunityRules() {
    }

    static void requireCommunityAccess(String supervisorCommunity, String targetCommunity, String message) {
        if (StringUtils.hasText(supervisorCommunity) && !supervisorCommunity.equals(targetCommunity)) {
            throw new BusinessException(403, message);
        }
    }
}
