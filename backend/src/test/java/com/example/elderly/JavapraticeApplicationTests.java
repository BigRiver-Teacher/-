package com.example.elderly;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
@org.springframework.test.context.TestPropertySource(properties = "jwt.secret=local-test-secret-with-at-least-32-bytes")
class JavapraticeApplicationTests {

    @Test
    void contextLoads() {
    }

}
