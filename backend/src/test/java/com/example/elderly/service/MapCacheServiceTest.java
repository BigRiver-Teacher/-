package com.example.elderly.service;

import com.example.elderly.dto.map.MapElderDTO;
import com.example.elderly.mapper.UserMapper;
import com.example.elderly.service.impl.MapCacheService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class MapCacheServiceTest {
    @Test
    void cacheIsScopedByIdentityAndRegionAndCanBeInvalidated() {
        MapCacheService cache = new MapCacheService(mock(UserMapper.class));
        ReflectionTestUtils.setField(cache, "enabled", true);
        ReflectionTestUtils.setField(cache, "ttlSeconds", 30L);
        AtomicInteger loads = new AtomicInteger();
        var loader = (java.util.function.Supplier<List<MapElderDTO>>) () -> { loads.incrementAndGet(); return List.of(new MapElderDTO()); };
        var first = cache.get("admin", 1L, "district", "东湖区", loader);
        var repeated = cache.get("admin", 1L, "district", "东湖区", loader);
        cache.get("staff", 1L, "district", "东湖区", loader);
        cache.get("admin", 2L, "district", "东湖区", loader);
        cache.get("admin", 1L, "district", "西湖区", loader);
        assertThat(repeated).isSameAs(first);
        assertThat(loads).hasValue(4);
        assertThat(first.version()).hasSize(64);
        cache.invalidateAll();
        cache.get("admin", 1L, "district", "东湖区", loader);
        assertThat(loads).hasValue(5);
    }

    @Test
    void zeroTtlDisablesStorage() {
        MapCacheService cache = new MapCacheService(mock(UserMapper.class));
        ReflectionTestUtils.setField(cache, "enabled", true);
        ReflectionTestUtils.setField(cache, "ttlSeconds", 0L);
        AtomicInteger loads = new AtomicInteger();
        var loader = (java.util.function.Supplier<List<MapElderDTO>>) () -> { loads.incrementAndGet(); return List.of(); };
        cache.get("admin", 1L, null, null, loader);
        cache.get("admin", 1L, null, null, loader);
        assertThat(loads).hasValue(2);
    }
}
