package com.example.elderly.service.impl;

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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ChatMessageServiceImplTest {
    @Mock private ConversationMapper conversationMapper;
    @Mock private MessageMapper messageMapper;
    @Mock private MessageAttachmentMapper attachmentMapper;
    @Mock private UserMapper userMapper;
    @Mock private NotificationHelper notificationHelper;
    @InjectMocks private ChatMessageServiceImpl chatMessageService;

    @Test
    void sendMessagePersistsMessageAndAttachmentsAndNotifiesPeer() {
        Conversation conversation = conversation(8L, 1L, 2L, "CONSULT");
        User sender = new User();
        sender.setId(1L);
        sender.setRole("elder");
        sender.setRealName("家属甲");
        ChatSendMessageDTO dto = new ChatSendMessageDTO();
        dto.setContent("您好");
        ChatSendMessageDTO.AttachmentItem item = new ChatSendMessageDTO.AttachmentItem();
        item.setFileName("photo.png");
        item.setFileType("image/png");
        item.setFilePath("/uploads/photo.png");
        item.setFileSize(12L);
        dto.setAttachments(List.of(item));
        when(conversationMapper.selectById(8L)).thenReturn(conversation);
        when(userMapper.selectById(1L)).thenReturn(sender);

        Message result = chatMessageService.sendMessage(8L, dto, 1L);

        assertThat(result.getContent()).isEqualTo("您好");
        assertThat(result.getContentType()).isEqualTo("TEXT");
        assertThat(result.getIsRead()).isZero();
        assertThat(result.getAttachments()).hasSize(1);
        assertThat(result.getAttachments().get(0).getFilePath()).isEqualTo("/uploads/photo.png");
        assertThat(conversation.getLastMessage()).isEqualTo("您好");
        assertThat(conversation.getLastMessageTime()).isNotNull();
        verify(messageMapper).insert(any(Message.class));
        verify(attachmentMapper).insert(any(MessageAttachment.class));
        verify(conversationMapper).updateById(conversation);
        verify(notificationHelper).notify(2L, "收到新消息", "家属甲：您好", "CHAT", "/expert/consult");
    }

    @Test
    void markReadRejectsUsersOutsideConversation() {
        when(conversationMapper.selectById(8L)).thenReturn(conversation(8L, 1L, 2L, "CONSULT"));

        assertThatThrownBy(() -> chatMessageService.markRead(8L, 3L))
                .isInstanceOf(BusinessException.class)
                .hasMessage("无权访问该会话");
    }

    @Test
    void messageListLoadsAttachmentsInMessageOrder() {
        Message first = new Message();
        first.setId(21L);
        first.setConversationId(8L);
        Message second = new Message();
        second.setId(22L);
        second.setConversationId(8L);
        MessageAttachment attachment = new MessageAttachment();
        attachment.setMessageId(22L);
        attachment.setFileName("photo.png");
        when(conversationMapper.selectById(8L)).thenReturn(conversation(8L, 1L, 2L, "CONSULT"));
        when(messageMapper.selectList(any())).thenReturn(List.of(first, second));
        when(attachmentMapper.selectByMessageIds(8L, List.of(21L, 22L))).thenReturn(List.of(attachment));

        List<Message> result = chatMessageService.listMessages(8L, 2L);

        assertThat(result).containsExactly(first, second);
        assertThat(first.getAttachments()).isEmpty();
        assertThat(second.getAttachments()).containsExactly(attachment);
    }

    private static Conversation conversation(Long id, Long familyId, Long serviceId, String type) {
        Conversation conversation = new Conversation();
        conversation.setId(id);
        conversation.setFamilyUserId(familyId);
        conversation.setServiceUserId(serviceId);
        conversation.setType(type);
        return conversation;
    }
}
