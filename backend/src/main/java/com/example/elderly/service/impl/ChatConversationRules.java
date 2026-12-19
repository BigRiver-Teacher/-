package com.example.elderly.service.impl;

import com.example.elderly.common.exception.BusinessException;

final class ChatConversationRules {

    static final String TYPE_CONSULT = "CONSULT";
    static final String TYPE_CAREGIVER = "CAREGIVER";

    private ChatConversationRules() {
    }

    static String normalizeType(String type) {
        String normalized = type == null ? "" : type.trim().toUpperCase();
        if (TYPE_CONSULT.equals(normalized) || TYPE_CAREGIVER.equals(normalized)) {
            return normalized;
        }
        throw new BusinessException(400, "不支持的会话类型：" + type);
    }

    static boolean isServiceRole(String role) {
        return "expert".equals(role) || "caregiver".equals(role) || "supervisor".equals(role);
    }
}
