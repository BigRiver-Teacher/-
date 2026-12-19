package com.example.elderly.controller;

import com.example.elderly.common.Result;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.entity.Elder;
import com.example.elderly.service.ElderPortalService;
import com.example.elderly.util.SecurityUtil;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 老人端门户（家属代办）。 */
@Tag(name = "老人门户")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/elder/portal")
public class ElderPortalController {
    private final ElderPortalService elderPortalService;

    @GetMapping("/me")
    public Result<Map<String, Object>> me() {
        return Result.success(elderPortalService.profile(currentElder()));
    }

    @GetMapping("/health")
    public Result<Map<String, Object>> health() {
        return Result.success(elderPortalService.health(currentElder()));
    }

    @GetMapping("/relation")
    public Result<Map<String, Object>> relation() {
        return Result.success(elderPortalService.relations(currentElder()));
    }

    @GetMapping("/reminder")
    public Result<Map<String, Object>> reminder() {
        return Result.success(elderPortalService.reminders(currentElder()));
    }

    @PostMapping("/rate")
    public Result<Boolean> rate(@RequestBody Map<String, Object> body) {
        Object conversationIdValue = body.get("conversationId");
        Object ratingValue = body.get("rating");
        if (conversationIdValue == null || ratingValue == null) {
            throw new BusinessException(400, "参数缺失");
        }
        Long conversationId = Long.valueOf(String.valueOf(conversationIdValue));
        Integer rating = Integer.valueOf(String.valueOf(ratingValue));
        String feedback = body.get("feedback") != null ? String.valueOf(body.get("feedback")) : null;
        elderPortalService.rate(currentElder(), conversationId, rating, feedback);
        return Result.success(true);
    }

    @GetMapping("/experts")
    public Result<List<Map<String, Object>>> experts() {
        return Result.success(elderPortalService.experts());
    }

    private Elder currentElder() {
        Elder elder = elderPortalService.currentElder(SecurityUtil.getLoginUserId());
        if (elder == null) {
            throw new BusinessException(404, "未关联老人档案");
        }
        return elder;
    }
}
