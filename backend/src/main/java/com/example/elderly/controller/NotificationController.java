package com.example.elderly.controller;

import lombok.RequiredArgsConstructor;
import com.example.elderly.common.Result;
import com.example.elderly.service.NotificationService;
import com.example.elderly.util.SecurityUtil;
import com.example.elderly.vo.NotificationVO;
import com.example.elderly.vo.PageVO;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

@Tag(name = "通知管理")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/notification")
public class NotificationController {
    private final NotificationService notificationService;

    private final org.springframework.jdbc.core.JdbcTemplate db;

    @PostMapping("/publish")
    @com.example.elderly.annotation.RequireRole({"admin"})
    public Result<Integer> publish(@jakarta.validation.Valid @RequestBody com.example.elderly.dto.NotificationPublishDTO dto) {
        int count=notificationService.publish(dto,SecurityUtil.getLoginUserId());
        return count==0 ? Result.fail(400,"没有符合条件的接收人") : Result.success(count);
    }

    @GetMapping("/publications")
    @com.example.elderly.annotation.RequireRole({"admin"})
    public Result<java.util.Map<String,Object>> publications() {
        Long uid=SecurityUtil.getLoginUserId();
        return Result.success(java.util.Map.of(
            "total",db.queryForObject("SELECT COUNT(*) FROM notification_publication WHERE publisher_id=? AND result='SENT'", Long.class,uid),
            "list",db.queryForList("SELECT * FROM notification_publication WHERE publisher_id=? ORDER BY id DESC LIMIT 50",uid)));
    }

    @GetMapping("/list")
    public Result<PageVO<NotificationVO>> list(
            @RequestParam(defaultValue="1")Integer pageNum,
            @RequestParam(defaultValue="10")Integer pageSize
    ){
        Long userId = SecurityUtil.getLoginUserId();
        PageVO<NotificationVO> page = notificationService.listNotification(userId, pageNum, pageSize);
        return Result.success(page);
    }
    @GetMapping("/count")
    public Result<Map<String,Long>>getUnReadCount(){
        Long userId = SecurityUtil.getLoginUserId();
        Long count = notificationService.getUnReadCount(userId);
        Map<String, Long> map = new HashMap<String, Long>();
        map.put("count",count);
        return Result.success(map);
    }
    @PutMapping("/{id}/read")
    public Result<Boolean> markRead(@PathVariable Long id){
        Long userId = SecurityUtil.getLoginUserId();
        notificationService.markRead(id,userId);
        return Result.success(true);
    }
    @PutMapping("/read-all")
    public  Result<Boolean> markAllRead(){
        Long userId = SecurityUtil.getLoginUserId();
        notificationService.markAllRead(userId);
        return Result.success(true);
    }
}
