package com.example.elderly.service.impl;

import com.example.elderly.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SupervisorCommunityRulesTest {

    @Test
    void allowsMatchingAndUnassignedSupervisorCommunities() {
        SupervisorCommunityRules.requireCommunityAccess("社区甲", "社区甲", "forbidden");
        SupervisorCommunityRules.requireCommunityAccess(null, "社区乙", "forbidden");
        SupervisorCommunityRules.requireCommunityAccess("  ", "社区乙", "forbidden");
    }

    @Test
    void rejectsCrossCommunityActionWithOperationSpecificMessage() {
        assertThatThrownBy(() -> SupervisorCommunityRules.requireCommunityAccess(
                "社区甲", "社区乙", "无权删除本社区以外的排班"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("无权删除本社区以外的排班");
    }
}
