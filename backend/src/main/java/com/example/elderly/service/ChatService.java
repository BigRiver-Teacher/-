package com.example.elderly.service;

import com.example.elderly.dto.chat.ChatCreateConversationDTO;
import com.example.elderly.dto.chat.ChatSendMessageDTO;
import com.example.elderly.entity.Message;
import com.example.elderly.entity.MessageAttachment;
import com.example.elderly.vo.chat.ChatPeerVO;
import com.example.elderly.vo.chat.ConversationVO;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

public interface ChatService {
    List<ConversationVO> listConversations(Long userId);

    /**
     * 当前用户可发起会话的对象列表。
     *
     * @param type CONSULT（专家咨询）/ CAREGIVER（联系陪护）；为空时按登录角色给出默认类型
     */
    List<ChatPeerVO> listPeers(String type, Long userId);

    List<Message> listMessages(Long conversationId, Long userId);

    Message sendMessage(Long conversationId, ChatSendMessageDTO dto, Long userId);

    Long createConversation(ChatCreateConversationDTO dto, Long userId);

    void markRead(Long conversationId, Long userId);

    MessageAttachment uploadAttachment(MultipartFile file);
}
