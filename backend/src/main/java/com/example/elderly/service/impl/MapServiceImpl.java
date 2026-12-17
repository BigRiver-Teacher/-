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

@Service
@RequiredArgsConstructor
public class MapServiceImpl implements MapService {

    private final MapMapper mapMapper;

    @Override
    public List<MapElderDTO> listEldersWithRelations() {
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
        return elders;
    }
}
