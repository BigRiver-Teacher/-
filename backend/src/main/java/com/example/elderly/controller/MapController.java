package com.example.elderly.controller;

import com.example.elderly.annotation.RequireRole;
import com.example.elderly.common.Result;
import com.example.elderly.dto.map.MapElderDTO;
import com.example.elderly.service.MapService;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import com.example.elderly.util.SecurityUtil;
import com.example.elderly.service.impl.MapCacheService;
import java.time.Duration;
import com.example.elderly.common.exception.BusinessException;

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
    private final MapCacheService mapCacheService;

    @PostMapping("/cache/invalidate")
    public Result<Void> invalidateCache() {
        mapCacheService.invalidateAll();
        return Result.success();
    }

    @GetMapping("/elders")
    public ResponseEntity<Result<List<MapElderDTO>>> listElders(
            @RequestParam(required = false) String province,
            @RequestParam(required = false) String city,
            @RequestParam(required = false) String district,
            @RequestParam(required = false) String community) {
        String level = null;
        String name = null;
        if (community != null && !community.isBlank()) { level = "community"; name = community; }
        else if (district != null && !district.isBlank()) { level = "district"; name = district; }
        else if (city != null && !city.isBlank()) { level = "city"; name = city; }
        else if (province != null && !province.isBlank()) { level = "province"; name = province; }
        final String selectedLevel = level;
        final String selectedName = name;

        Long userId = SecurityUtil.getLoginUserId();
        String role = mapCacheService.currentRole(userId);
        if (level != null && !java.util.List.of("province", "city", "district", "community").contains(level)) {
            throw new BusinessException(400, "区域层级无效");
        }
        MapCacheService.CachedMapData cached = mapCacheService.get(role, userId, selectedLevel, selectedName,
                () -> mapService.listEldersWithRelations(selectedLevel, selectedName));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofSeconds(mapCacheService.getTtlSeconds())).cachePrivate().mustRevalidate())
                .header(HttpHeaders.ETAG, cached.etag())
                .header("X-Data-Version", cached.version())
                .header("X-Data-Updated-At", cached.updatedAt())
                .body(Result.success(cached.data()));
    }
}
