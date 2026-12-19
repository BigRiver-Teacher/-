package com.example.elderly.service.impl;

import com.example.elderly.dto.map.MapElderDTO;
import com.example.elderly.dto.map.MapRelationDTO;
import com.example.elderly.mapper.MapMapper;
import com.example.elderly.service.MapService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Comparator;
import java.util.stream.Collectors;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@Service
@RequiredArgsConstructor
public class MapServiceImpl implements MapService {

    private final MapMapper mapMapper;

    @Override
    public List<MapElderDTO> listEldersWithRelations() {
        return listEldersWithRelations(null, null);
    }

    @Override
    public List<MapElderDTO> listEldersWithRelations(String regionLevel, String regionName) {
        List<MapElderDTO> elders = mapMapper.selectElders();

        Map<Long, MapElderDTO> index = new LinkedHashMap<>();
        for (MapElderDTO elder : elders) {
            elder.setExperts(new ArrayList<>());
            elder.setCaregivers(new ArrayList<>());
            index.put(elder.getId(), elder);
        }

        for (MapRelationDTO row : mapMapper.selectElderExperts()) {
            MapElderDTO elder = index.get(row.getElderId());
            if (elder != null) {
                elder.getExperts().add(new MapElderDTO.Person(row.getId(), row.getName(), row.getTitle()));
            }
        }
        for (MapRelationDTO row : mapMapper.selectElderCaregivers()) {
            MapElderDTO elder = index.get(row.getElderId());
            if (elder != null) {
                elder.getCaregivers().add(new MapElderDTO.Person(row.getId(), row.getName(), row.getTitle()));
            }
        }
        return elders.stream().filter(elder -> matchesRegion(elder.getAddress(), regionLevel, regionName)).toList();
    }

    @Override
    public Map<String, String> getDataMetadata(String regionLevel, String regionName) {
        List<MapElderDTO> elders = listEldersWithRelations(regionLevel, regionName);
        StringBuilder source = new StringBuilder();
        elders.stream().sorted(Comparator.comparing(MapElderDTO::getId)).forEach(elder -> source.append(elder));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(source.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder version = new StringBuilder();
            for (byte value : digest) version.append(String.format("%02x", value));
            return Map.of("version", version.toString(), "updatedAt", LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    static boolean matchesRegion(String address, String level, String name) {
        if (name == null || name.isBlank()) return true;
        if (address == null) return false;
        if (level != null && !List.of("province", "city", "district", "county", "community", "省", "市", "区", "县", "小区").contains(level.trim().toLowerCase())) {
            throw new IllegalArgumentException("Unsupported region level");
        }
        return address.contains(name.trim());
    }
}
