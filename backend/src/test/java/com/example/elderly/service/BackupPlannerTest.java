package com.example.elderly.service;
import static org.assertj.core.api.Assertions.*;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import com.example.elderly.service.BackupPlanner.Plan;

class BackupPlannerTest {
    @Test void schedulesStrictlyAfterAndClampsMonthEnd() {
        LocalDateTime at=LocalDateTime.parse("2024-01-31T04:00");
        Plan monthly=new Plan("monthly","04:00",31,30);
        assertThat(monthly.next(at)).isEqualTo("2024-02-29T04:00");
        assertThat(monthly.next(monthly.next(at))).isEqualTo("2024-03-31T04:00");
        assertThat(new Plan("weekly","04:00",3,7).next(at)).isEqualTo(at.plusDays(7));
        assertThat(new Plan("daily","04:01",1,7).next(at)).isEqualTo(at.plusMinutes(1));
        assertThat(new Plan("disabled","04:01",1,7).next(at)).isNull();
        assertThatThrownBy(()->new Plan("weekly","33:00",1,7).next(at)).hasMessageContaining("时间");
    }
}
