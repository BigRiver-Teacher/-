package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.example.elderly.entity.Conversation;
import com.example.elderly.entity.Message;
import com.example.elderly.entity.User;
import com.example.elderly.mapper.ConversationMapper;
import com.example.elderly.mapper.ElderMapper;
import com.example.elderly.mapper.MessageMapper;
import com.example.elderly.mapper.UserMapper;
import com.example.elderly.service.ChatContactService;
import com.example.elderly.service.ChatMessageService;
import com.example.elderly.vo.chat.ConversationVO;
import com.example.elderly.vo.chat.ChatPeerVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyCollection;

@ExtendWith(MockitoExtension.class)
class ChatServiceImplTest {
    @Mock private ConversationMapper conversationMapper;
    @Mock private MessageMapper messageMapper;
    @Mock private UserMapper userMapper;
    @Mock private ElderMapper elderMapper;
    @Mock private ChatContactService chatContactService;
    @Mock private ChatMessageService chatMessageService;
    @InjectMocks private ChatServiceImpl chatService;

    @Test
    void conversationListKeepsPeerRoleAndUnreadCountWithBatchLoadedUsers() {
        Conversation first = conversation(10L, 1L, 2L, "家属甲", "专家乙");
        Conversation second = conversation(11L, 1L, 3L, "家属甲", "护工丙");
        User expert = user(2L, "expert");
        User caregiver = user(3L, "caregiver");
        MessageMapper.UnreadCount count = new MessageMapper.UnreadCount();
        count.setConversationId(10L);
        count.setUnreadCount(4L);

        when(conversationMapper.selectList(any(Wrapper.class))).thenReturn(List.of(first, second));
        when(userMapper.selectBatchIds(anyCollection())).thenReturn(List.of(expert, caregiver));
        when(messageMapper.selectUnreadCounts(List.of(10L, 11L), 1L)).thenReturn(List.of(count));

        List<ConversationVO> result = chatService.listConversations(1L);

        assertThat(result).extracting(ConversationVO::getId).containsExactly(10L, 11L);
        assertThat(result).extracting(ConversationVO::getPeerRole).containsExactly("expert", "caregiver");
        assertThat(result).extracting(ConversationVO::getUnreadCount).containsExactly(4L, 0L);
        assertThat(result).extracting(ConversationVO::getPeerName).containsExactly("专家乙", "护工丙");
    }

    @Test
    void messageOperationsDelegateToMessageService() {
        Message message = message(21L, 4L, 2L);
        when(chatMessageService.listMessages(4L, 1L)).thenReturn(List.of(message));

        List<Message> result = chatService.listMessages(4L, 1L);

        assertThat(result).containsExactly(message);
        verify(chatMessageService).listMessages(4L, 1L);
        chatService.markRead(4L, 1L);
        verify(chatMessageService).markRead(4L, 1L);
    }

    @Test
    void peerListingDelegatesToContactService() {
        ChatPeerVO peer = new ChatPeerVO();
        when(chatContactService.listPeers("CAREGIVER", 1L)).thenReturn(List.of(peer));

        List<ChatPeerVO> result = chatService.listPeers("CAREGIVER", 1L);

        assertThat(result).containsExactly(peer);
        verify(chatContactService).listPeers("CAREGIVER", 1L);
    }

    private static Conversation conversation(Long id, Long familyId, Long serviceId, String familyName, String serviceName) {
        Conversation conversation = new Conversation();
        conversation.setId(id);
        conversation.setFamilyUserId(familyId);
        conversation.setServiceUserId(serviceId);
        conversation.setFamilyName(familyName);
        conversation.setServiceName(serviceName);
        conversation.setCreateTime(LocalDateTime.of(2026, 12, 17, 10, 0));
        return conversation;
    }

    private static User user(Long id, String role) {
        User user = new User();
        user.setId(id);
        user.setRole(role);
        return user;
    }

    private static Message message(Long id, Long conversationId, Long senderId) {
        Message message = new Message();
        message.setId(id);
        message.setConversationId(conversationId);
        message.setSenderId(senderId);
        message.setCreateTime(LocalDateTime.of(2026, 12, 17, 10, (int) (id % 60)));
        return message;
    }

}
