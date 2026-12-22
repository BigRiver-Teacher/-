package com.example.elderly;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = "care.enabled=false")
@org.springframework.test.context.TestPropertySource(properties = "jwt.secret=local-test-secret-with-at-least-32-bytes")
class JavapraticeApplicationTests {
    // 上下文验证不应启动连接本地开发库的定时任务；调度行为由独立 MySQL 集成测试覆盖。
    @org.springframework.boot.test.mock.mockito.MockBean
    private org.springframework.scheduling.TaskScheduler taskScheduler;

    @Test
    void contextLoads() {
    }

}
