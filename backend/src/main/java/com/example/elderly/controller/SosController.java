package com.example.elderly.controller;

import com.example.elderly.common.Result;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.entity.Elder;
import com.example.elderly.service.SosService;
import com.example.elderly.util.SecurityUtil;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 老人端一键呼救。 */
@Tag(name = "一键呼救")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/elder/sos")
public class SosController {
    private final SosService sosService;
    private final com.example.elderly.mapper.ElderMapper elders;
    private final com.example.elderly.care.CareAccess access;

    @PostMapping
    public Result<Map<String, Object>> sos(@RequestBody(required = false) Map<String, String> body) {
        Long userId = SecurityUtil.getLoginUserId();
        var actor=access.actor();
        com.example.elderly.care.CareAccess.allow(actor.family());
        Elder elder;
        if(body!=null && body.get("elderId")!=null){
            Long id=Long.valueOf(body.get("elderId"));
            access.require(actor,id);elder=elders.selectById(id);
        }else elder = sosService.currentElder(userId);
        if (elder == null) {
            throw new BusinessException(404, "未关联老人档案");
        }
        String location = body != null && StringUtils.hasText(body.get("location"))
                ? body.get("location") : elder.getAddress();
        return Result.success(sosService.trigger(elder, userId, location));
    }
}
