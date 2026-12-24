package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.example.elderly.entity.Caregiver;
import com.example.elderly.entity.ElderCaregiver;
import com.example.elderly.entity.ElderExpert;
import com.example.elderly.entity.ElderFamily;
import com.example.elderly.entity.Expert;
import com.example.elderly.entity.User;
import com.example.elderly.mapper.CareGiverMapper;
import com.example.elderly.mapper.ElderCaregiverMapper;
import com.example.elderly.mapper.ElderExpertMapper;
import com.example.elderly.mapper.ElderFamilyMapper;
import com.example.elderly.mapper.ExpertMapper;
import com.example.elderly.mapper.UserMapper;
import com.example.elderly.vo.chat.ChatPeerVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ChatContactServiceImplTest {
    @Mock private UserMapper userMapper;
    @Mock private ElderFamilyMapper elderFamilyMapper;
    @Mock private ElderExpertMapper elderExpertMapper;
    @Mock private ElderCaregiverMapper elderCaregiverMapper;
    @Mock private ExpertMapper expertMapper;
    @Mock private CareGiverMapper careGiverMapper;
    @InjectMocks private ChatContactServiceImpl contactService;

    @Test
    void caregiverPeersAreBatchLoadedAndDeduplicatedPerElderAndPeer() {
        when(userMapper.selectById(1L)).thenReturn(user(1L, "elder"));
        when(elderFamilyMapper.selectList(any(Wrapper.class))).thenReturn(List.of(
                family(100L, 8L, "老人甲", 1L), family(101L, 8L, "老人甲", 1L),
                family(200L, 9L, "老人乙", 1L)));
        when(elderCaregiverMapper.selectList(any(Wrapper.class))).thenReturn(List.of(
                caregiverRelation(8L, 4L), caregiverRelation(8L, 4L), caregiverRelation(9L, 4L)));
        Caregiver caregiver = new Caregiver();
        caregiver.setId(4L);
        caregiver.setName("护工乙");
        caregiver.setUserId(2L);
        caregiver.setPosition("CAREGIVER");
        caregiver.setCommunity("社区甲");
        when(careGiverMapper.selectBatchIds(anyCollection())).thenReturn(List.of(caregiver));

        List<ChatPeerVO> result = contactService.listPeers("CAREGIVER", 1L);

        assertThat(result).hasSize(2);
        assertThat(result).extracting(ChatPeerVO::getElderId).containsExactly(8L, 9L);
        assertThat(result).extracting(ChatPeerVO::getPeerUserId).containsOnly(2L);
        assertThat(result).extracting(ChatPeerVO::getPeerRole).containsOnly("caregiver");
    }

    @Test
    void servicePeersKeepFirstFamilyForEachElderWhileBatchLoadingRelations() {
        when(userMapper.selectById(7L)).thenReturn(user(7L, "expert"));
        Expert expert = new Expert();
        expert.setId(3L);
        expert.setUserId(7L);
        when(expertMapper.selectOne(any(Wrapper.class))).thenReturn(expert);
        ElderExpert firstRelation = new ElderExpert();
        firstRelation.setElderId(8L);
        firstRelation.setExpertId(3L);
        ElderExpert secondRelation = new ElderExpert();
        secondRelation.setElderId(9L);
        secondRelation.setExpertId(3L);
        when(elderExpertMapper.selectList(any(Wrapper.class))).thenReturn(List.of(firstRelation, secondRelation));
        when(elderFamilyMapper.selectList(any(Wrapper.class))).thenReturn(List.of(
                family(100L, 8L, "老人甲", 1L), family(101L, 8L, "重复家属行", 1L),
                family(200L, 9L, "老人乙", 2L)));

        List<ChatPeerVO> result = contactService.listPeers("CONSULT", 7L);

        assertThat(result).hasSize(2);
        assertThat(result).extracting(ChatPeerVO::getElderId).containsExactly(8L, 9L);
        assertThat(result).extracting(ChatPeerVO::getPeerUserId).containsExactly(1L, 2L);
        assertThat(result).extracting(ChatPeerVO::getPeerName).containsExactly("家属甲", "家属甲");
    }

    private static User user(Long id, String role) {
        User user = new User();
        user.setId(id);
        user.setRole(role);
        return user;
    }

    private static ElderFamily family(Long id, Long elderId, String elderName, Long familyUserId) {
        ElderFamily family = new ElderFamily();
        family.setId(id);
        family.setElderId(elderId);
        family.setElderName(elderName);
        family.setFamilyName("家属甲");
        family.setRelationship("子女");
        family.setFamilyUserId(familyUserId);
        return family;
    }

    private static ElderCaregiver caregiverRelation(Long elderId, Long caregiverId) {
        ElderCaregiver relation = new ElderCaregiver();
        relation.setElderId(elderId);
        relation.setCaregiverId(caregiverId);
        return relation;
    }
}
