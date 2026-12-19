package com.example.elderly.common;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import static org.assertj.core.api.Assertions.*;

class InspectionResultTest {
    @ParameterizedTest
    @CsvSource({"合格,A", "Pass,A", "QUALIFIED,A", "不合格,C", "fail,C", "UNQUALIFIED,C", "需整改,B", "need_fix,B", "NEED_RECTIFY,B"})
    void ratings(String value, String rating) {
        assertThat(InspectionResult.valueOf(InspectionResult.require(value)).rating).isEqualTo(rating);
    }
    @ParameterizedTest @NullAndEmptySource @ValueSource(strings={" ", "Other"})
    void unknownCannotPass(String value) {
        assertThat(InspectionResult.parse(value).rating).isEqualTo("待评估");
        assertThatThrownBy(() -> InspectionResult.require(value)).hasMessageContaining("检查结果");
    }
}
