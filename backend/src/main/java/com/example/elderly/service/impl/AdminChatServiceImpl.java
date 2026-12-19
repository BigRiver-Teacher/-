package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.entity.Conversation;
import com.example.elderly.entity.Message;
import com.example.elderly.entity.MessageAttachment;
import com.example.elderly.entity.User;
import com.example.elderly.mapper.ConversationMapper;
import com.example.elderly.mapper.MessageAttachmentMapper;
import com.example.elderly.mapper.MessageMapper;
import com.example.elderly.mapper.UserMapper;
import com.example.elderly.service.AdminChatService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AdminChatServiceImpl implements AdminChatService {

    private final ConversationMapper conversationMapper;
    private final MessageMapper messageMapper;
    private final MessageAttachmentMapper attachmentMapper;
    private final UserMapper userMapper;

    @Override
    public List<Conversation> listConversations(Long userId) {
        checkAdmin(userId);
        return conversationMapper.selectList(new LambdaQueryWrapper<Conversation>()
                .eq(Conversation::getIsDeleted, 0)
                .orderByDesc(Conversation::getLastMessageTime));
    }

    @Override
    public List<Message> listMessages(Long userId, Long conversationId) {
        checkAdmin(userId);
        List<Message> messages = messageMapper.selectList(new LambdaQueryWrapper<Message>()
                .eq(Message::getConversationId, conversationId)
                .orderByAsc(Message::getCreateTime));
        if (messages.isEmpty()) {
            return messages;
        }
        List<Long> messageIds = messages.stream().map(Message::getId).toList();
        List<MessageAttachment> attachments = attachmentMapper.selectList(
                new LambdaQueryWrapper<MessageAttachment>().in(MessageAttachment::getMessageId, messageIds));
        Map<Long, List<MessageAttachment>> attachmentsByMessage = attachments.stream()
                .collect(Collectors.groupingBy(MessageAttachment::getMessageId));
        messages.forEach(message -> message.setAttachments(
                attachmentsByMessage.getOrDefault(message.getId(), List.of())));
        return messages;
    }

    private void checkAdmin(Long userId) {
        User user = userMapper.selectById(userId);
        if (user == null || (!"admin".equals(user.getRole()) && !"staff".equals(user.getRole()))) {
            throw new BusinessException(403, "无权限访问对话监管");
        }
    }
}
