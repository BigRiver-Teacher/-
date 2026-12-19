package com.example.elderly.service.impl;

import com.example.elderly.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChatConversationRulesTest {

    @Test
    void normalizesSupportedTypesAndPreservesUnsupportedTypeError() {
        assertThat(ChatConversationRules.normalizeType(" consult "))
                .isEqualTo(ChatConversationRules.TYPE_CONSULT);
        assertThat(ChatConversationRules.normalizeType("Caregiver"))
                .isEqualTo(ChatConversationRules.TYPE_CAREGIVER);

        assertThatThrownBy(() -> ChatConversationRules.normalizeType("unknown"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("不支持的会话类型：unknown");
    }

    @Test
    void recognizesServiceRolesAndLeavesFamilyRoleAsFamily() {
        assertThat(ChatConversationRules.isServiceRole("expert")).isTrue();
        assertThat(ChatConversationRules.isServiceRole("caregiver")).isTrue();
        assertThat(ChatConversationRules.isServiceRole("supervisor")).isTrue();
        assertThat(ChatConversationRules.isServiceRole("elder")).isFalse();
        assertThat(ChatConversationRules.isServiceRole("EXPERT")).isFalse();
    }
}
