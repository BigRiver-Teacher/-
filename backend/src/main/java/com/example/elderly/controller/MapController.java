package com.example.elderly.controller;

import com.example.elderly.annotation.RequireRole;
import com.example.elderly.common.Result;
import com.example.elderly.dto.map.MapElderDTO;
import com.example.elderly.service.MapService;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 管理大屏·地图预览模块的数据接口。
 *
 * <p>只提供老人点位（含服务专家/陪护姓名），用于大屏四级下钻打点。</p>
 */
@Tag(name = "地图预览")
@RestController
@RequestMapping("/api/map")
@RequiredArgsConstructor
@RequireRole({"admin", "staff"})
public class MapController {

    private final MapService mapService;

    @GetMapping("/elders")
    public Result<List<MapElderDTO>> listElders() {
        return Result.success(mapService.listEldersWithRelations());
    }
}
