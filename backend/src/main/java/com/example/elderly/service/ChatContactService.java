package com.example.elderly.service;

import com.example.elderly.vo.chat.ChatPeerVO;

import java.util.List;

/** Resolves chat contacts and the business records associated with chat participants. */
public interface ChatContactService {
    List<ChatPeerVO> listPeers(String type, Long userId);

    Long resolveServiceId(String role, Long userId);

    Long resolveServiceIdByUser(String role, Long serviceUserId);

    Long resolveFamilyUserId(Long elderId);
}
