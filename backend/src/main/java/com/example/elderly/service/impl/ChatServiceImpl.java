package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.dto.chat.ChatCreateConversationDTO;
import com.example.elderly.dto.chat.ChatSendMessageDTO;
import com.example.elderly.entity.Conversation;
import com.example.elderly.entity.Elder;
import com.example.elderly.entity.Message;
import com.example.elderly.entity.MessageAttachment;
import com.example.elderly.entity.User;
import com.example.elderly.mapper.ConversationMapper;
import com.example.elderly.mapper.ElderMapper;
import com.example.elderly.mapper.MessageMapper;
import com.example.elderly.mapper.UserMapper;
import com.example.elderly.service.AttachmentStorageService;
import com.example.elderly.service.ChatContactService;
import com.example.elderly.service.ChatMessageService;
import com.example.elderly.service.ChatService;
import com.example.elderly.vo.chat.ChatPeerVO;
import com.example.elderly.vo.chat.ConversationVO;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class ChatServiceImpl implements ChatService {

    @Resource
    private ConversationMapper conversationMapper;
    @Resource
    private MessageMapper messageMapper;
    @Resource
    private ChatMessageService chatMessageService;
    @Resource
    private UserMapper userMapper;
    @Resource
    private ElderMapper elderMapper;
    @Resource private com.example.elderly.care.CareAccess careAccess;
    @Resource
    private ChatContactService chatContactService;
    /** 附件校验与文件系统操作由独立服务负责。 */
    @Resource
    private AttachmentStorageService attachmentStorageService;

    @Override
    public List<ConversationVO> listConversations(Long userId) {
        List<Conversation> conversations = conversationMapper.selectList(new LambdaQueryWrapper<Conversation>()
                .and(w -> w.eq(Conversation::getFamilyUserId, userId).or().eq(Conversation::getServiceUserId, userId))
                .eq(Conversation::getIsDeleted, 0)
                // 空会话没有 last_message_time，用创建时间兜底，保证新建的空会话也能排在顶部
                .last("ORDER BY COALESCE(last_message_time, create_time) DESC, id DESC"));
        if(conversations.stream().anyMatch(c->c.getElderId()!=null)){
            var actor=careAccess.actor();
            if(actor.family()||actor.worker()){
                var ids=new java.util.HashSet<>(careAccess.ids(actor));
                conversations=conversations.stream().filter(c->ids.contains(c.getElderId())).toList();
            }
        }
        if (conversations.isEmpty()) {
            return List.of();
        }

        List<Long> peerIds = conversations.stream()
                .map(conversation -> userId.equals(conversation.getFamilyUserId())
                        ? conversation.getServiceUserId() : conversation.getFamilyUserId())
                .filter(java.util.Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
        Map<Long, User> peersById = peerIds.isEmpty()
                ? Map.of()
                : userMapper.selectBatchIds(peerIds).stream()
                        .collect(Collectors.toMap(User::getId, user -> user, (first, ignored) -> first));
        List<Long> conversationIds = conversations.stream()
                .map(Conversation::getId)
                .collect(Collectors.toList());
        Map<Long, Long> unreadByConversation = messageMapper.selectUnreadCounts(conversationIds, userId).stream()
                .collect(Collectors.toMap(MessageMapper.UnreadCount::getConversationId,
                        MessageMapper.UnreadCount::getUnreadCount));

        return conversations.stream().map(c -> {
            ConversationVO vo = new ConversationVO();
            vo.setId(c.getId());
            vo.setType(c.getType());
            vo.setElderId(c.getElderId());
            vo.setElderName(c.getElderName());
            vo.setLastMessage(c.getLastMessage());
            vo.setLastMessageTime(c.getLastMessageTime() != null ? c.getLastMessageTime() : c.getCreateTime());
            vo.setStatus(c.getStatus());
            vo.setCreateTime(c.getCreateTime());
            boolean isFamily = userId.equals(c.getFamilyUserId());
            vo.setPeerName(isFamily ? c.getServiceName() : c.getFamilyName());
            vo.setPeerUserId(isFamily ? c.getServiceUserId() : c.getFamilyUserId());
            Long peerUserId = isFamily ? c.getServiceUserId() : c.getFamilyUserId();
            User peerUser = peersById.get(peerUserId);
            vo.setPeerRole(peerUser != null ? peerUser.getRole() : (isFamily ? "expert" : "elder"));
            vo.setUnreadCount(unreadByConversation.getOrDefault(c.getId(), 0L));
            return vo;
        }).collect(Collectors.toList());
    }

    /**
     * 汇总「当前账号可以发起会话的对象」。
     * 家属端 → 负责该老人的专家/陪护；专家、陪护端 → 其负责老人的家属账号。
     * 这样各端「新建对话」都能用同一套接口，不必各自维护联系人列表。
     */
    @Override
    public List<ChatPeerVO> listPeers(String type, Long userId) {
        return chatContactService.listPeers(type, userId);
    }

    @Override
    public List<Message> listMessages(Long conversationId, Long userId) {
        return chatMessageService.listMessages(conversationId, userId);
    }

    @Override
    @Transactional
    public Message sendMessage(Long conversationId, ChatSendMessageDTO dto, Long userId) {
        return chatMessageService.sendMessage(conversationId, dto, userId);
    }

    /**
     * 新建会话。
     * <p>与旧实现的区别：</p>
     * <ol>
     *   <li>不再按「老人 + 服务方 + 类型」无脑复用已有会话 —— 那会让「新建对话」永远返回旧会话，
     *       若旧会话属于其他家属账号，前端随后拉消息就会 403「无权访问该会话」；</li>
     *   <li>只有在「同一对会话双方 + 同类型 + OPEN + 一条消息都没有」时才复用，避免连点产生空壳；</li>
     *   <li>家属端与专家/陪护端都可以发起，方向由登录角色判定，不再把服务方误写成家属方。</li>
     * </ol>
     */
    @Override
    @Transactional
    public Long createConversation(ChatCreateConversationDTO dto, Long userId) {
        String convType = ChatConversationRules.normalizeType(dto.getType());
        User me = userMapper.selectById(userId);
        if (me == null) {
            throw new BusinessException(401, "登录状态已失效，请重新登录");
        }
        String role = me.getRole() == null ? "" : me.getRole();

        Long familyUserId;
        Long serviceUserId;
        Long serviceId = dto.getServiceId();

        if (ChatConversationRules.isServiceRole(role)) {
            serviceUserId = userId;
            if (serviceId == null) {
                serviceId = chatContactService.resolveServiceId(role, userId);
            }
            familyUserId = dto.getFamilyUserId() != null ? dto.getFamilyUserId() : chatContactService.resolveFamilyUserId(dto.getElderId());
            if (familyUserId == null) {
                throw new BusinessException(400, "该老人未绑定家属账号，暂时无法发起会话");
            }
        } else {
            familyUserId = userId;
            serviceUserId = dto.getServiceUserId();
            if (serviceUserId == null) {
                throw new BusinessException(400, "请选择对话对象");
            }
        }
        if (familyUserId.equals(serviceUserId)) {
            throw new BusinessException(400, "不能与自己创建会话");
        }
        Elder elder = elderMapper.selectById(dto.getElderId());
        if (elder == null) {
            throw new BusinessException(404, "老人档案不存在");
        }
        // 服务方与家庭均由有效关系确定，不能以客户端填写的档案号替代账号。
        var actor=careAccess.actor();
        careAccess.require(actor,elder.getId());
        com.example.elderly.care.CareAccess.allow(actor.family() || ChatConversationRules.isServiceRole(role));
        var serviceAccount=userMapper.selectById(serviceUserId);
        com.example.elderly.care.CareAccess.allow(serviceAccount!=null && "active".equalsIgnoreCase(serviceAccount.getStatus()) &&
                ("CONSULT".equals(convType)?"expert".equals(serviceAccount.getRole()):"caregiver".equals(serviceAccount.getRole())));
        careAccess.requireFamily(familyUserId,elder.getId());
        serviceId=chatContactService.resolveServiceIdByUser(serviceAccount.getRole(),serviceUserId);
        com.example.elderly.care.CareAccess.allow(serviceId!=null);
        if(!"CONSULT".equals(convType))careAccess.requireWorker(serviceUserId,elder.getId());

        Conversation reusable = conversationMapper.selectOne(new LambdaQueryWrapper<Conversation>()
                .eq(Conversation::getType, convType)
                .eq(Conversation::getElderId, dto.getElderId())
                .eq(Conversation::getFamilyUserId, familyUserId)
                .eq(Conversation::getServiceUserId, serviceUserId)
                .eq(Conversation::getIsDeleted, 0)
                .eq(Conversation::getStatus, "OPEN")
                .orderByDesc(Conversation::getId)
                .last("LIMIT 1"));
        if (reusable != null) {
            Long messageCount = messageMapper.selectCount(new LambdaQueryWrapper<Message>()
                    .eq(Message::getConversationId, reusable.getId()));
            if (messageCount == null || messageCount == 0) {
                return reusable.getId();
            }
        }

        User familyUser = userMapper.selectById(familyUserId);
        User serviceUser = userMapper.selectById(serviceUserId);
        LocalDateTime now = LocalDateTime.now();
        Conversation c = new Conversation();
        c.setType(convType);
        c.setElderId(elder.getId());
        c.setElderName(elder.getName() != null ? elder.getName() : "");
        c.setFamilyUserId(familyUserId);
        c.setFamilyName(familyUser != null ? familyUser.getRealName() : "");
        c.setServiceUserId(serviceUserId);
        c.setServiceId(serviceId);
        c.setServiceName(serviceUser != null ? serviceUser.getRealName() : "");
        c.setStatus("OPEN");
        // 空会话也要有排序依据，否则会沉到列表底部，用户以为「新建没成功」
        c.setLastMessageTime(now);
        c.setCreateTime(now);
        c.setIsDeleted(0);
        conversationMapper.insert(c);
        return c.getId();
    }

    @Override
    public void markRead(Long conversationId, Long userId) {
        chatMessageService.markRead(conversationId, userId);
    }

    @Override
    public MessageAttachment uploadAttachment(MultipartFile file) {
        return attachmentStorageService.store(file);
    }

}
