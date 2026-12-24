package com.example.elderly.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;

@Slf4j
@Component
@RequiredArgsConstructor
public class SchemaRepair {
    private final JdbcTemplate jdbc;

    @PostConstruct
    public void repair() {
        applyMigrations();
        addColumn("alert", "eta", "ALTER TABLE alert ADD eta DATETIME NULL");
        addColumn("care_visit", "assigned_until", "ALTER TABLE care_visit ADD assigned_until DATETIME NULL");
        addColumn("care_visit", "proof_version", "ALTER TABLE care_visit ADD proof_version INT NOT NULL DEFAULT 1");
    }

    private void applyMigrations() {
        try {
            ResourceDatabasePopulator populator = new ResourceDatabasePopulator();
            populator.setContinueOnError(false);
            for (int i = 1; i <= 14; i++) {
                String name = String.format("migrations/%03d_%s.sql", i, switch (i) {
                    case 1 -> "repairs"; case 2 -> "care"; case 3 -> "scope";
                    case 4 -> "alert_archive"; case 5 -> "admin_system"; case 6 -> "device_and_history";
                    case 7 -> "custom_scope"; case 8 -> "preference_capacity"; case 9 -> "intervention";
                    case 10 -> "delivery"; case 11 -> "mobile"; case 12 -> "resident";
                    case 13 -> "resident_voice"; default -> "dispatch_location";
                });
                populator.addScript(new ClassPathResource(name));
            }
            populator.execute(jdbc.getDataSource());
            log.info("数据库增量迁移检查完成");
        } catch (Exception e) {
            log.warn("数据库增量迁移未完全执行：{}", e.getMessage());
        }
    }

    private void addColumn(String table, String column, String ddl) {
        try {
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name=? AND column_name=?",
                    Integer.class, table, column);
            if (count != null && count == 0) {
                jdbc.execute(ddl);
                log.info("数据库结构已补齐：{}.{}", table, column);
            }
        } catch (Exception e) {
            log.warn("数据库结构检查失败 {}.{}：{}", table, column, e.getMessage());
        }
    }
}
