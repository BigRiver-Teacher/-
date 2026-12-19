package com.example.elderly.service.impl;

import com.example.elderly.dto.map.MapElderDTO;
import com.example.elderly.entity.User;
import com.example.elderly.mapper.UserMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import lombok.RequiredArgsConstructor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

@Service
@RequiredArgsConstructor
public class MapCacheService {
    private final UserMapper userMapper;
    @Value("${app.map.cache.enabled:true}")
    private boolean enabled;

    @Value("${app.map.cache.ttl-seconds:30}")
    private long ttlSeconds;

    private final Map<String, CacheEntry> entries = new ConcurrentHashMap<>();

    public CachedMapData get(String role, Long userId, String level, String name, Supplier<List<MapElderDTO>> loader) {
        String key = role + ":" + userId + ":" + normalize(level) + ":" + normalize(name);
        long now = System.currentTimeMillis();
        CacheEntry cached = enabled ? entries.get(key) : null;
        if (cached != null && cached.expiresAtMillis > now) return cached.data;

        List<MapElderDTO> data = List.copyOf(loader.get());
        String version = hash(data);
        String updatedAt = LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        CachedMapData value = new CachedMapData(data, version, updatedAt, "\"" + version + "\"");
        if (enabled && ttlSeconds > 0) entries.put(key, new CacheEntry(value, now + ttlSeconds * 1000));
        return value;
    }

    public void invalidateAll() { entries.clear(); }
    public long getTtlSeconds() { return Math.max(0, ttlSeconds); }
    public String currentRole() { return "admin-or-staff"; }
    public String currentRole(Long userId) {
        User user = userMapper.selectById(userId);
        return user == null ? "unknown" : user.getRole();
    }

    private static String normalize(String value) { return value == null ? "" : value.trim().toLowerCase(); }

    private static String hash(List<MapElderDTO> data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            StringBuilder normalized = new StringBuilder();
            for (MapElderDTO elder : data) normalized.append(elder).append('|');
            byte[] bytes = digest.digest(normalized.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder();
            for (byte value : bytes) result.append(String.format("%02x", value));
            return result.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    private record CacheEntry(CachedMapData data, long expiresAtMillis) {}
    public record CachedMapData(List<MapElderDTO> data, String version, String updatedAt, String etag) {}
}
