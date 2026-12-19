package com.example.elderly.care;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import jakarta.annotation.PostConstruct;

@Data
@Component
@ConfigurationProperties(prefix="care")
public class CareSettings {
    private boolean enabled=true;
    private int responseMinutes=3;
    private int lateMinutes=15;
    private int followHours=24;
    private int photoRetentionDays=0;
    @PostConstruct void validate(){
        CareAccess.check(responseMinutes>0 && lateMinutes>0 && followHours>0,"照护时限必须为正数");
    }
}
