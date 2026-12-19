package com.example.elderly.service;

import com.example.elderly.entity.Conversation;
import com.example.elderly.entity.Message;

import java.util.List;

/** 管理员对话监管业务。 */
public interface AdminChatService {
    List<Conversation> listConversations(Long userId);

    List<Message> listMessages(Long userId, Long conversationId);
}
