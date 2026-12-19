package com.example.elderly.common;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import static org.assertj.core.api.Assertions.*;

class AlertLevelTest {
    @ParameterizedTest
    @CsvSource({"urgent,high", "CrItIcAl,high", " HIGH ,high", "important,medium", "Medium,medium", "normal,low", "LOW,low"})
    void normalizesLegacyCodes(String raw, String expected) {
        assertThat(AlertLevelEnum.require(raw).getCode()).isEqualTo(expected);
    }

    @ParameterizedTest @NullAndEmptySource @ValueSource(strings = {"mystery", " "})
    void neverDowngradesUnknownValues(String value) {
        assertThat(AlertLevelEnum.getByCode(value)).isEmpty();
        assertThatThrownBy(() -> AlertLevelEnum.require(value)).hasMessage("未知告警等级");
    }
}
