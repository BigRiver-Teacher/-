package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.elderly.common.exception.BusinessException;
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
import com.example.elderly.service.ChatContactService;
import com.example.elderly.vo.chat.ChatPeerVO;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
public class ChatContactServiceImpl implements ChatContactService {

    @Resource private UserMapper userMapper;
    @Resource private ElderFamilyMapper elderFamilyMapper;
    @Resource private ElderExpertMapper elderExpertMapper;
    @Resource private ElderCaregiverMapper elderCaregiverMapper;
    @Resource private ExpertMapper expertMapper;
    @Resource private CareGiverMapper careGiverMapper;

    @Override
    public List<ChatPeerVO> listPeers(String type, Long userId) {
        String convType = ChatConversationRules.normalizeType(type);
        User me = userMapper.selectById(userId);
        if (me == null) {
            throw new BusinessException(401, "登录状态已失效，请重新登录");
        }
        String role = me.getRole() == null ? "" : me.getRole();
        Map<String, ChatPeerVO> peers = new LinkedHashMap<>();

        if (ChatConversationRules.isServiceRole(role)) {
            Long serviceId = resolveServiceId(role, userId);
            List<Long> elderIds = listMyElderIds(role, serviceId);
            Map<Long, ElderFamily> familiesByElder = firstFamilies(elderIds);
            for (Long elderId : elderIds) {
                ElderFamily family = familiesByElder.get(elderId);
                if (family == null || family.getFamilyUserId() == null) {
                    continue;
                }
                ChatPeerVO peer = new ChatPeerVO();
                peer.setType(convType);
                peer.setElderId(elderId);
                peer.setElderName(family.getElderName());
                peer.setPeerUserId(family.getFamilyUserId());
                peer.setPeerName(family.getFamilyName());
                peer.setPeerRole("elder");
                peer.setFamilyUserId(family.getFamilyUserId());
                peer.setServiceId(serviceId);
                peer.setSubtitle("家属·" + relationshipText(family.getRelationship()));
                peers.putIfAbsent(peerKey(peer), peer);
            }
            return new ArrayList<>(peers.values());
        }

        List<ElderFamily> myFamilies = elderFamilyMapper.selectList(new LambdaQueryWrapper<ElderFamily>()
                .eq(ElderFamily::getFamilyUserId, userId));
        List<Long> elderIds = myFamilies.stream().map(ElderFamily::getElderId)
                .filter(Objects::nonNull).distinct().collect(Collectors.toList());
        Map<Long, List<ElderCaregiver>> caregiverRelationsByElder = new LinkedHashMap<>();
        Map<Long, Caregiver> caregiversById = new LinkedHashMap<>();
        Map<Long, List<ElderExpert>> expertRelationsByElder = new LinkedHashMap<>();
        Map<Long, Expert> expertsById = new LinkedHashMap<>();
        List<Expert> availableExperts = List.of();

        if (ChatConversationRules.TYPE_CAREGIVER.equals(convType)) {
            List<ElderCaregiver> relations = selectCaregiverRelations(elderIds);
            relations.stream().collect(Collectors.groupingBy(ElderCaregiver::getElderId, LinkedHashMap::new, Collectors.toList()))
                    .forEach(caregiverRelationsByElder::put);
            List<Long> caregiverIds = relations.stream().map(ElderCaregiver::getCaregiverId)
                    .filter(Objects::nonNull).distinct().collect(Collectors.toList());
            if (!caregiverIds.isEmpty()) {
                careGiverMapper.selectBatchIds(caregiverIds).forEach(caregiver -> caregiversById.putIfAbsent(caregiver.getId(), caregiver));
            }
        } else {
            List<ElderExpert> relations = selectExpertRelations(elderIds);
            relations.stream().collect(Collectors.groupingBy(ElderExpert::getElderId, LinkedHashMap::new, Collectors.toList()))
                    .forEach(expertRelationsByElder::put);
            List<Long> expertIds = relations.stream().map(ElderExpert::getExpertId)
                    .filter(Objects::nonNull).distinct().collect(Collectors.toList());
            if (!expertIds.isEmpty()) {
                expertMapper.selectBatchIds(expertIds).forEach(expert -> expertsById.putIfAbsent(expert.getId(), expert));
            }
            boolean needsFallback = elderIds.stream().anyMatch(elderId -> expertRelationsByElder
                    .getOrDefault(elderId, List.of()).stream().map(ElderExpert::getExpertId)
                    .filter(Objects::nonNull).noneMatch(expertsById::containsKey));
            if (needsFallback) {
                availableExperts = expertMapper.selectList(new LambdaQueryWrapper<Expert>().isNotNull(Expert::getUserId));
            }
        }

        for (ElderFamily family : myFamilies) {
            if (family.getElderId() == null) {
                continue;
            }
            if (ChatConversationRules.TYPE_CAREGIVER.equals(convType)) {
                for (ElderCaregiver relation : caregiverRelationsByElder.getOrDefault(family.getElderId(), List.of())) {
                    Caregiver caregiver = caregiversById.get(relation.getCaregiverId());
                    if (caregiver == null || caregiver.getUserId() == null) {
                        continue;
                    }
                    ChatPeerVO peer = new ChatPeerVO();
                    peer.setType(convType);
                    peer.setElderId(family.getElderId());
                    peer.setElderName(family.getElderName());
                    peer.setPeerUserId(caregiver.getUserId());
                    peer.setPeerName(caregiver.getName());
                    peer.setPeerRole("caregiver");
                    peer.setServiceId(caregiver.getId());
                    peer.setFamilyUserId(userId);
                    peer.setSubtitle(joinNonBlank(caregiverPositionText(caregiver.getPosition()), caregiver.getCommunity()));
                    peers.putIfAbsent(peerKey(peer), peer);
                }
            } else {
                List<Expert> experts = new ArrayList<>();
                for (ElderExpert relation : expertRelationsByElder.getOrDefault(family.getElderId(), List.of())) {
                    Expert expert = expertsById.get(relation.getExpertId());
                    if (expert != null) {
                        experts.add(expert);
                    }
                }
                if (experts.isEmpty()) {
                    experts.addAll(availableExperts);
                }
                for (Expert expert : experts) {
                    if (expert.getUserId() == null) {
                        continue;
                    }
                    ChatPeerVO peer = new ChatPeerVO();
                    peer.setType(convType);
                    peer.setElderId(family.getElderId());
                    peer.setElderName(family.getElderName());
                    peer.setPeerUserId(expert.getUserId());
                    peer.setPeerName(expert.getName());
                    peer.setPeerRole("expert");
                    peer.setServiceId(expert.getId());
                    peer.setFamilyUserId(userId);
                    peer.setSubtitle(joinNonBlank(expert.getTitle(), expert.getSpecialty()));
                    peers.putIfAbsent(peerKey(peer), peer);
                }
            }
        }
        return new ArrayList<>(peers.values());
    }

    @Override
    public Long resolveServiceId(String role, Long userId) {
        return resolveServiceIdByUser(role, userId);
    }

    @Override
    public Long resolveServiceIdByUser(String role, Long serviceUserId) {
        if ("expert".equals(role)) {
            Expert expert = expertMapper.selectOne(new LambdaQueryWrapper<Expert>()
                    .eq(Expert::getUserId, serviceUserId).last("LIMIT 1"));
            return expert != null ? expert.getId() : null;
        }
        Caregiver caregiver = careGiverMapper.selectOne(new LambdaQueryWrapper<Caregiver>()
                .eq(Caregiver::getUserId, serviceUserId).last("LIMIT 1"));
        return caregiver != null ? caregiver.getId() : null;
    }

    @Override
    public Long resolveFamilyUserId(Long elderId) {
        if (elderId == null) {
            return null;
        }
        ElderFamily family = elderFamilyMapper.selectOne(new LambdaQueryWrapper<ElderFamily>()
                .eq(ElderFamily::getElderId, elderId).isNotNull(ElderFamily::getFamilyUserId).last("LIMIT 1"));
        return family != null ? family.getFamilyUserId() : null;
    }

    private List<Long> listMyElderIds(String role, Long serviceId) {
        if (serviceId == null) {
            return List.of();
        }
        if ("expert".equals(role)) {
            return elderExpertMapper.selectList(new LambdaQueryWrapper<ElderExpert>()
                            .eq(ElderExpert::getExpertId, serviceId)).stream()
                    .map(ElderExpert::getElderId).filter(Objects::nonNull).collect(Collectors.toList());
        }
        return elderCaregiverMapper.selectList(new LambdaQueryWrapper<ElderCaregiver>()
                        .eq(ElderCaregiver::getCaregiverId, serviceId)).stream()
                .map(ElderCaregiver::getElderId).filter(Objects::nonNull).collect(Collectors.toList());
    }

    private Map<Long, ElderFamily> firstFamilies(List<Long> elderIds) {
        if (elderIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, ElderFamily> families = new LinkedHashMap<>();
        elderFamilyMapper.selectList(new LambdaQueryWrapper<ElderFamily>().in(ElderFamily::getElderId, elderIds)
                        .isNotNull(ElderFamily::getFamilyUserId).orderByAsc(ElderFamily::getId))
                .forEach(family -> families.putIfAbsent(family.getElderId(), family));
        return families;
    }

    private List<ElderCaregiver> selectCaregiverRelations(List<Long> elderIds) {
        return elderIds.isEmpty() ? List.of() : elderCaregiverMapper.selectList(
                new LambdaQueryWrapper<ElderCaregiver>().in(ElderCaregiver::getElderId, elderIds));
    }

    private List<ElderExpert> selectExpertRelations(List<Long> elderIds) {
        return elderIds.isEmpty() ? List.of() : elderExpertMapper.selectList(
                new LambdaQueryWrapper<ElderExpert>().in(ElderExpert::getElderId, elderIds));
    }

    private String peerKey(ChatPeerVO peer) {
        return peer.getType() + "-" + peer.getElderId() + "-" + peer.getPeerUserId();
    }

    private String caregiverPositionText(String position) {
        if (position == null || position.isBlank()) {
            return "";
        }
        switch (position.toUpperCase()) {
            case "SENIOR_CAREGIVER":
                return "高级护工";
            case "CAREGIVER":
                return "护工";
            case "CARE_SUPERVISOR":
            case "NURSING_SUPERVISOR":
                return "护理主管";
            case "REHAB_NURSE":
                return "康复护士";
            case "PSYCHO_COUNSELOR":
                return "心理辅导员";
            default:
                return position;
        }
    }

    private String relationshipText(String relationship) {
        if (relationship == null || relationship.isBlank()) {
            return "家属";
        }
        switch (relationship.toUpperCase()) {
            case "SON":
                return "儿子";
            case "DAUGHTER":
                return "女儿";
            case "SPOUSE":
                return "配偶";
            case "GUARDIAN":
                return "监护人";
            case "RELATIVE":
                return "亲属";
            default:
                return relationship;
        }
    }

    private String joinNonBlank(String first, String second) {
        StringBuilder result = new StringBuilder();
        if (first != null && !first.isBlank()) {
            result.append(first);
        }
        if (second != null && !second.isBlank()) {
            if (result.length() > 0) {
                result.append(" · ");
            }
            result.append(second);
        }
        return result.toString();
    }
}
