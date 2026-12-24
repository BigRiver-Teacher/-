package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.dto.chat.ChatSendMessageDTO;
import com.example.elderly.entity.Conversation;
import com.example.elderly.entity.Message;
import com.example.elderly.entity.MessageAttachment;
import com.example.elderly.entity.User;
import com.example.elderly.mapper.ConversationMapper;
import com.example.elderly.mapper.MessageAttachmentMapper;
import com.example.elderly.mapper.MessageMapper;
import com.example.elderly.mapper.UserMapper;
import com.example.elderly.service.ChatMessageService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class ChatMessageServiceImpl implements ChatMessageService {

    @Resource private com.example.elderly.care.CareAccess access;
    private static final String TYPE_CAREGIVER = "CAREGIVER";

    @Resource
    private ConversationMapper conversationMapper;
    @Resource
    private MessageMapper messageMapper;
    @Resource
    private MessageAttachmentMapper attachmentMapper;
    @Resource
    private UserMapper userMapper;
    @Resource
    private NotificationHelper notificationHelper;

    @Override
    public List<Message> listMessages(Long conversationId, Long userId) {
        checkAccess(conversationId, userId);
        List<Message> messages = messageMapper.selectList(new LambdaQueryWrapper<Message>()
                .eq(Message::getConversationId, conversationId)
                .orderByAsc(Message::getCreateTime));
        if (messages.isEmpty()) {
            return messages;
        }
        List<Long> messageIds = messages.stream().map(Message::getId).collect(Collectors.toList());
        Map<Long, List<MessageAttachment>> attachmentsByMessage = attachmentMapper
                .selectByMessageIds(conversationId, messageIds).stream()
                .collect(Collectors.groupingBy(MessageAttachment::getMessageId));
        messages.forEach(message -> message.setAttachments(
                attachmentsByMessage.getOrDefault(message.getId(), List.of())));
        return messages;
    }

    @Override
    @Transactional
    public Message sendMessage(Long conversationId, ChatSendMessageDTO dto, Long userId) {
        Conversation conversation = checkAccess(conversationId, userId);
        User sender = userMapper.selectById(userId);
        Message message = new Message();
        message.setConversationId(conversationId);
        message.setSenderId(userId);
        message.setSenderRole(sender != null ? sender.getRole() : "elder");
        message.setSenderName(sender != null ? sender.getRealName() : "");
        message.setContent(dto.getContent());
        message.setContentType(dto.getContentType() == null ? "TEXT" : dto.getContentType());
        message.setIsRead(0);
        message.setCreateTime(LocalDateTime.now());
        messageMapper.insert(message);

        List<MessageAttachment> attachments = new ArrayList<>();
        if (dto.getAttachments() != null) {
            for (ChatSendMessageDTO.AttachmentItem item : dto.getAttachments()) {
                MessageAttachment attachment = new MessageAttachment();
                attachment.setMessageId(message.getId());
                attachment.setConversationId(conversationId);
                attachment.setFileName(item.getFileName());
                attachment.setFileType(item.getFileType());
                attachment.setFilePath(item.getFilePath());
                attachment.setFileSize(item.getFileSize());
                attachment.setCreateTime(LocalDateTime.now());
                attachmentMapper.insert(attachment);
                attachments.add(attachment);
            }
        }
        message.setAttachments(attachments);
        conversation.setLastMessage(dto.getContent());
        conversation.setLastMessageTime(LocalDateTime.now());
        conversationMapper.updateById(conversation);

        Long receiverId = userId.equals(conversation.getFamilyUserId())
                ? conversation.getServiceUserId() : conversation.getFamilyUserId();
        if (receiverId != null && !receiverId.equals(userId)) {
            String link = notificationLink(conversation, receiverId);
            notificationHelper.notify(receiverId, "收到新消息",
                    (sender != null ? sender.getRealName() : "") + "："
                            + (dto.getContent() != null ? dto.getContent() : "[图片]"),
                    "CHAT", link);
        }
        return message;
    }

    @Override
    public void markRead(Long conversationId, Long userId) {
        checkAccess(conversationId, userId);
        LambdaUpdateWrapper<Message> update = new LambdaUpdateWrapper<>();
        update.eq(Message::getConversationId, conversationId)
                .ne(Message::getSenderId, userId)
                .eq(Message::getIsRead, 0)
                .set(Message::getIsRead, 1);
        messageMapper.update(null, update);
    }

    private Conversation checkAccess(Long conversationId, Long userId) {
        Conversation conversation = conversationMapper.selectById(conversationId);
        if (conversation == null || (!userId.equals(conversation.getFamilyUserId())
                && !userId.equals(conversation.getServiceUserId()))) {
            throw new BusinessException(403, "无权访问该会话");
        }
        if(conversation.getElderId()!=null){
            access.requireFamily(conversation.getFamilyUserId(),conversation.getElderId());
            if(TYPE_CAREGIVER.equals(conversation.getType()))access.requireWorker(conversation.getServiceUserId(),conversation.getElderId());
        }
        return conversation;
    }

    private String notificationLink(Conversation conversation, Long receiverId) {
        if (TYPE_CAREGIVER.equals(conversation.getType())) {
            return receiverId.equals(conversation.getServiceUserId())
                    ? "/caregiver/workbench" : "/elder/caregiver";
        }
        return receiverId.equals(conversation.getServiceUserId())
                ? "/expert/consult" : "/elder/consult";
    }
}
