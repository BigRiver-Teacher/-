package com.example.elderly.service;

import com.example.elderly.dto.chat.ChatSendMessageDTO;
import com.example.elderly.entity.Message;

import java.util.List;

public interface ChatMessageService {
    List<Message> listMessages(Long conversationId, Long userId);

    Message sendMessage(Long conversationId, ChatSendMessageDTO dto, Long userId);

    void markRead(Long conversationId, Long userId);
}
