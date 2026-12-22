package com.example.elderly.service.impl;

import com.example.elderly.care.CareNotices;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class NotificationHelper {
    private final CareNotices notices;

    public void sos(long userId, long alertId) {
        notices.sos(userId, alertId);
    }
    public void notify(Long userId, String title, String content, String type, String link) {
        if (userId != null) notices.business(userId, title, content, type, link);
    }
}
