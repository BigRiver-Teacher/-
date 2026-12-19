package com.example.elderly.service;

import com.example.elderly.dto.map.MapElderDTO;
import com.example.elderly.dto.map.MapRelationDTO;
import com.example.elderly.mapper.MapMapper;
import com.example.elderly.service.impl.MapServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;

@ExtendWith(MockitoExtension.class)
class MapServiceImplTest {

    @Mock
    private MapMapper mapMapper;

    @InjectMocks
    private MapServiceImpl mapService;

    @Test
    void groupsRelationsByElderAndIgnoresOrphanRows() {
        MapElderDTO elder = new MapElderDTO();
        elder.setId(1L);
        elder.setName("张三");

        MapRelationDTO expert = relation(1L, 10L, "专家甲", "主任医师");
        MapRelationDTO orphan = relation(99L, 11L, "不存在", "专家");
        MapRelationDTO caregiver = relation(1L, 20L, "陪护乙", "护理主管");

        when(mapMapper.selectElders()).thenReturn(List.of(elder));
        when(mapMapper.selectElderExperts()).thenReturn(List.of(expert, orphan));
        when(mapMapper.selectElderCaregivers()).thenReturn(List.of(caregiver));

        List<MapElderDTO> result = mapService.listEldersWithRelations();

        assertThat(result).singleElement().satisfies(item -> {
            assertThat(item.getExperts()).extracting(MapElderDTO.Person::getName)
                    .containsExactly("专家甲");
            assertThat(item.getCaregivers()).extracting(MapElderDTO.Person::getName)
                    .containsExactly("陪护乙");
        });
    }

    @Test
    void filtersEldersByRegionAndKeepsRelations() {
        MapElderDTO inRegion = new MapElderDTO();
        inRegion.setId(1L);
        inRegion.setName("张三");
        inRegion.setAddress("江西省南昌市东湖区百花小区");
        MapElderDTO outsideRegion = new MapElderDTO();
        outsideRegion.setId(2L);
        outsideRegion.setName("李四");
        outsideRegion.setAddress("江西省南昌市西湖区桃花小区");
        when(mapMapper.selectElders()).thenReturn(List.of(inRegion, outsideRegion));
        when(mapMapper.selectElderExperts()).thenReturn(List.of(relation(1L, 10L, "专家甲", "主任医师")));
        when(mapMapper.selectElderCaregivers()).thenReturn(List.of());

        List<MapElderDTO> result = mapService.listEldersWithRelations("district", "东湖区");

        assertThat(result).singleElement().satisfies(item -> {
            assertThat(item.getName()).isEqualTo("张三");
            assertThat(item.getExperts()).extracting(MapElderDTO.Person::getName).containsExactly("专家甲");
        });
    }

    private static MapRelationDTO relation(Long elderId, Long id, String name, String title) {
        MapRelationDTO relation = new MapRelationDTO();
        relation.setElderId(elderId);
        relation.setId(id);
        relation.setName(name);
        relation.setTitle(title);
        return relation;
    }
}
