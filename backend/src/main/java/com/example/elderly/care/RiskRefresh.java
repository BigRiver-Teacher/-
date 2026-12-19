package com.example.elderly.care;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Component
@RequiredArgsConstructor
class RiskRefresh {
    private final CareSettings settings;
    private final RiskService risks;
    private final JdbcTemplate db;
    @TransactionalEventListener(fallbackExecution=true)
    public void changed(CareChanged event){
        if(!settings.isEnabled())return;
        try{risks.refresh(event.elderId());}
        catch(Exception ex){log.error("老人 #{} 风险重评失败，将在下次批量评估重试",event.elderId(),ex);}
    }
    @Scheduled(cron="0 0 0 * * *",zone="Asia/Shanghai")
    @EventListener(ApplicationReadyEvent.class)
    public void daily(){
        if(!settings.isEnabled())return;
        try{
            for(long elder:db.queryForList("SELECT id FROM care_resident ORDER BY id",Long.class))changed(new CareChanged(elder));
        }catch(Exception ex){log.error("风险评估未启动，请检查数据库增量迁移",ex);}
    }
}
