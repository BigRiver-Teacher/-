package com.example.elderly.service;

import com.example.elderly.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import static org.assertj.core.api.Assertions.*;
import static com.example.elderly.service.InterventionProgress.planned;

class InterventionProgressTest {
    private final LocalDate start = LocalDate.of(2028,2,28);
    @Test void includesBothEndpointsAndLeapDay() {
        assertThat(planned("每日2次",start,start.plusDays(2),0)).isEqualTo(6);
        assertThat(planned("DAILY",start,start,0)).isOne();
        assertThat(planned("THREE_TIMES_WEEKLY",start,start.plusDays(13),0)).isEqualTo(6);
        assertThat(planned("每周4次",start,start.plusDays(7),0)).isEqualTo(5);
    }
    @Test void pauseReducesEffectiveCalendarPeriod() {
        assertThat(planned("MONTHLY",start,start.plusDays(2),0)).isEqualTo(2);
        assertThat(planned("MONTHLY",start,start.plusDays(2),1)).isOne();
        assertThat(planned("TWICE_WEEKLY",start,start.plusDays(7),1)).isEqualTo(2);
        assertThat(planned("每日1次",start,start.plusDays(2),4)).isZero();
    }
    @Test void pausesClipToPlanAndExcludeResumeDayEvenWhenPlanEndsAtMidnight() {
        var end = start.plusDays(2);
        assertThat(InterventionProgress.pausedDays(start,end,end,end)).isZero();
        assertThat(InterventionProgress.pausedDays(start,end,start.minusDays(1),end)).isEqualTo(2);
        assertThat(InterventionProgress.pausedDays(start,end,start.minusDays(1),end.plusDays(1))).isEqualTo(3);
        assertThat(InterventionProgress.pausedDays(start,end,end.plusDays(1),end.plusDays(3))).isZero();
    }
    @Test void rejectsUnknownFrequenciesAndInvalidIntervals() {
        assertThatThrownBy(()->planned("有时",start,start,0)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(()->planned("WEEKLY",start,start.minusDays(1),0)).isInstanceOf(BusinessException.class);
    }
}
