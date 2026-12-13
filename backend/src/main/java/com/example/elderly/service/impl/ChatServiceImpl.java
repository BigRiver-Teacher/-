package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.dto.chat.ChatCreateConversationDTO;
import com.example.elderly.dto.chat.ChatSendMessageDTO;
import com.example.elderly.entity.Caregiver;
import com.example.elderly.entity.Conversation;
import com.example.elderly.entity.Elder;
import com.example.elderly.entity.ElderCaregiver;
import com.example.elderly.entity.ElderExpert;
import com.example.elderly.entity.ElderFamily;
import com.example.elderly.entity.Expert;
import com.example.elderly.entity.Message;
import com.example.elderly.entity.MessageAttachment;
import com.example.elderly.entity.User;
import com.example.elderly.mapper.CareGiverMapper;
import com.example.elderly.mapper.ConversationMapper;
import com.example.elderly.mapper.ElderCaregiverMapper;
import com.example.elderly.mapper.ElderExpertMapper;
import com.example.elderly.mapper.ElderFamilyMapper;
import com.example.elderly.mapper.ElderMapper;
import com.example.elderly.mapper.ExpertMapper;
import com.example.elderly.mapper.MessageAttachmentMapper;
import com.example.elderly.mapper.MessageMapper;
import com.example.elderly.mapper.UserMapper;
import com.example.elderly.service.ChatService;
import com.example.elderly.vo.chat.ChatPeerVO;
import com.example.elderly.vo.chat.ConversationVO;
import jakarta.annotation.Resource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class ChatServiceImpl implements ChatService {

    private static final String TYPE_CONSULT = "CONSULT";
    private static final String TYPE_CAREGIVER = "CAREGIVER";

    /** 附件大小上限，与 application.properties 的 multipart 配置保持一致。 */
    private static final long MAX_ATTACHMENT_SIZE = 10 * 1024 * 1024L;

    /** 允许的附件扩展名：图片 + 常用文档，与前端 accept 保持一致。 */
    private static final Set<String> ALLOWED_ATTACHMENT_EXTENSIONS = Set.of(
            "jpg", "jpeg", "png", "gif", "bmp", "webp", "pdf", "doc", "docx");

    @Resource
    private ConversationMapper conversationMapper;
    @Resource
    private MessageMapper messageMapper;
    @Resource
    private MessageAttachmentMapper attachmentMapper;
    @Resource
    private UserMapper userMapper;
    @Resource
    private ElderMapper elderMapper;
    @Resource
    private ElderFamilyMapper elderFamilyMapper;
    @Resource
    private ElderExpertMapper elderExpertMapper;
    @Resource
    private ElderCaregiverMapper elderCaregiverMapper;
    @Resource
    private ExpertMapper expertMapper;
    @Resource
    private CareGiverMapper careGiverMapper;
    @Resource
    private NotificationHelper notificationHelper;

    /** 附件根目录，与 WebConfig 的 /uploads/** 映射使用同一配置项。 */
    @Value("${app.upload.dir:uploads}")
    private String uploadDir;

    @Override
    public List<ConversationVO> listConversations(Long userId) {
        List<Conversation> conversations = conversationMapper.selectList(new LambdaQueryWrapper<Conversation>()
                .and(w -> w.eq(Conversation::getFamilyUserId, userId).or().eq(Conversation::getServiceUserId, userId))
                .eq(Conversation::getIsDeleted, 0)
                // 空会话没有 last_message_time，用创建时间兜底，保证新建的空会话也能排在顶部
                .last("ORDER BY COALESCE(last_message_time, create_time) DESC, id DESC"));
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
            User peerUser = userMapper.selectById(isFamily ? c.getServiceUserId() : c.getFamilyUserId());
            vo.setPeerRole(peerUser != null ? peerUser.getRole() : (isFamily ? "expert" : "elder"));
            Long unread = messageMapper.selectCount(new LambdaQueryWrapper<Message>()
                    .eq(Message::getConversationId, c.getId())
                    .eq(Message::getIsRead, 0)
                    .ne(Message::getSenderId, userId));
            vo.setUnreadCount(unread);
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
        String convType = normalizeType(type);
        User me = userMapper.selectById(userId);
        if (me == null) {
            throw new BusinessException(401, "登录状态已失效，请重新登录");
        }
        String role = me.getRole() == null ? "" : me.getRole();

        // key = elderId + peerUserId + type，避免同一老人重复出现同一个联系人
        Map<String, ChatPeerVO> peers = new LinkedHashMap<>();

        if (isServiceRole(role)) {
            Long myServiceId = resolveServiceId(role, userId);
            for (Long elderId : listMyElderIds(role, myServiceId)) {
                ElderFamily family = firstFamily(elderId);
                if (family == null || family.getFamilyUserId() == null) {
                    continue;
                }
                ChatPeerVO vo = new ChatPeerVO();
                vo.setType(convType);
                vo.setElderId(elderId);
                vo.setElderName(family.getElderName());
                vo.setPeerUserId(family.getFamilyUserId());
                vo.setPeerName(family.getFamilyName());
                vo.setPeerRole("elder");
                vo.setFamilyUserId(family.getFamilyUserId());
                vo.setServiceId(myServiceId);
                vo.setSubtitle("家属·" + relationshipText(family.getRelationship()));
                peers.putIfAbsent(peerKey(vo), vo);
            }
            return new ArrayList<>(peers.values());
        }

        // 家属端：先定位自己的老人，再按会话类型找服务方
        List<ElderFamily> myElders = elderFamilyMapper.selectList(new LambdaQueryWrapper<ElderFamily>()
                .eq(ElderFamily::getFamilyUserId, userId));
        for (ElderFamily family : myElders) {
            if (family.getElderId() == null) {
                continue;
            }
            if (TYPE_CAREGIVER.equals(convType)) {
                for (ElderCaregiver rel : elderCaregiverMapper.selectList(new LambdaQueryWrapper<ElderCaregiver>()
                        .eq(ElderCaregiver::getElderId, family.getElderId()))) {
                    Caregiver cg = rel.getCaregiverId() == null ? null : careGiverMapper.selectById(rel.getCaregiverId());
                    if (cg == null || cg.getUserId() == null) {
                        continue;
                    }
                    ChatPeerVO vo = new ChatPeerVO();
                    vo.setType(convType);
                    vo.setElderId(family.getElderId());
                    vo.setElderName(family.getElderName());
                    vo.setPeerUserId(cg.getUserId());
                    vo.setPeerName(cg.getName());
                    vo.setPeerRole("caregiver");
                    vo.setServiceId(cg.getId());
                    vo.setFamilyUserId(userId);
                    vo.setSubtitle(joinNonBlank(caregiverPositionText(cg.getPosition()), cg.getCommunity()));
                    peers.putIfAbsent(peerKey(vo), vo);
                }
            } else {
                List<ElderExpert> relations = elderExpertMapper.selectList(new LambdaQueryWrapper<ElderExpert>()
                        .eq(ElderExpert::getElderId, family.getElderId()));
                List<Expert> experts = new ArrayList<>();
                for (ElderExpert rel : relations) {
                    Expert ex = rel.getExpertId() == null ? null : expertMapper.selectById(rel.getExpertId());
                    if (ex != null) {
                        experts.add(ex);
                    }
                }
                if (experts.isEmpty()) {
                    // 未建立服务关系的老人，退化为「全部可咨询专家」，避免新建对话入口不可用
                    experts.addAll(expertMapper.selectList(new LambdaQueryWrapper<Expert>()
                            .isNotNull(Expert::getUserId)));
                }
                for (Expert ex : experts) {
                    if (ex.getUserId() == null) {
                        continue;
                    }
                    ChatPeerVO vo = new ChatPeerVO();
                    vo.setType(convType);
                    vo.setElderId(family.getElderId());
                    vo.setElderName(family.getElderName());
                    vo.setPeerUserId(ex.getUserId());
                    vo.setPeerName(ex.getName());
                    vo.setPeerRole("expert");
                    vo.setServiceId(ex.getId());
                    vo.setFamilyUserId(userId);
                    vo.setSubtitle(joinNonBlank(ex.getTitle(), ex.getSpecialty()));
                    peers.putIfAbsent(peerKey(vo), vo);
                }
            }
        }
        return new ArrayList<>(peers.values());
    }

    @Override
    public List<Message> listMessages(Long conversationId, Long userId) {
        checkAccess(conversationId, userId);
        List<Message> messages = messageMapper.selectList(new LambdaQueryWrapper<Message>()
                .eq(Message::getConversationId, conversationId)
                .orderByAsc(Message::getCreateTime));
        for (Message m : messages) {
            List<MessageAttachment> atts = attachmentMapper.selectList(new LambdaQueryWrapper<MessageAttachment>()
                    .eq(MessageAttachment::getMessageId, m.getId()));
            m.setAttachments(atts);
        }
        return messages;
    }

    @Override
    @Transactional
    public Message sendMessage(Long conversationId, ChatSendMessageDTO dto, Long userId) {
        Conversation c = checkAccess(conversationId, userId);
        User sender = userMapper.selectById(userId);
        Message msg = new Message();
        msg.setConversationId(conversationId);
        msg.setSenderId(userId);
        msg.setSenderRole(sender != null ? sender.getRole() : "elder");
        msg.setSenderName(sender != null ? sender.getRealName() : "");
        msg.setContent(dto.getContent());
        msg.setContentType(dto.getContentType() == null ? "TEXT" : dto.getContentType());
        msg.setIsRead(0);
        msg.setCreateTime(LocalDateTime.now());
        messageMapper.insert(msg);
        List<MessageAttachment> atts = new ArrayList<>();
        if (dto.getAttachments() != null) {
            for (ChatSendMessageDTO.AttachmentItem item : dto.getAttachments()) {
                MessageAttachment att = new MessageAttachment();
                att.setMessageId(msg.getId());
                att.setConversationId(conversationId);
                att.setFileName(item.getFileName());
                att.setFileType(item.getFileType());
                att.setFilePath(item.getFilePath());
                att.setFileSize(item.getFileSize());
                att.setCreateTime(LocalDateTime.now());
                attachmentMapper.insert(att);
                atts.add(att);
            }
        }
        msg.setAttachments(atts);
        c.setLastMessage(dto.getContent());
        c.setLastMessageTime(LocalDateTime.now());
        conversationMapper.updateById(c);

        // 站内通知：新消息通知接收方
        Long receiverId = userId.equals(c.getFamilyUserId()) ? c.getServiceUserId() : c.getFamilyUserId();
        if (receiverId != null && !receiverId.equals(userId)) {
            String link;
            if (TYPE_CAREGIVER.equals(c.getType())) {
                link = receiverId.equals(c.getServiceUserId()) ? "/caregiver/workbench" : "/elder/caregiver";
            } else {
                link = receiverId.equals(c.getServiceUserId()) ? "/expert/consult" : "/elder/consult";
            }
            notificationHelper.notify(receiverId, "收到新消息",
                    (sender != null ? sender.getRealName() : "") + "：" + (dto.getContent() != null ? dto.getContent() : "[图片]"),
                    "CHAT", link);
        }
        return msg;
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
        String convType = normalizeType(dto.getType());
        User me = userMapper.selectById(userId);
        if (me == null) {
            throw new BusinessException(401, "登录状态已失效，请重新登录");
        }
        String role = me.getRole() == null ? "" : me.getRole();

        Long familyUserId;
        Long serviceUserId;
        Long serviceId = dto.getServiceId();

        if (isServiceRole(role)) {
            serviceUserId = userId;
            if (serviceId == null) {
                serviceId = resolveServiceId(role, userId);
            }
            familyUserId = dto.getFamilyUserId() != null ? dto.getFamilyUserId() : resolveFamilyUserId(dto.getElderId());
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
        if (serviceId == null) {
            serviceId = resolveServiceIdByUser(role, serviceUserId);
        }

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
        checkAccess(conversationId, userId);
        LambdaUpdateWrapper<Message> update = new LambdaUpdateWrapper<>();
        update.eq(Message::getConversationId, conversationId)
                .ne(Message::getSenderId, userId)
                .eq(Message::getIsRead, 0)
                .set(Message::getIsRead, 1);
        messageMapper.update(null, update);
    }

    @Override
    public MessageAttachment uploadAttachment(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(400, "上传文件不能为空");
        }
        if (file.getSize() > MAX_ATTACHMENT_SIZE) {
            throw new BusinessException(400, "附件不能超过 10MB");
        }
        // 只取原始文件名的最后一段，避免 ../ 或 C:\ 之类的路径参与拼路径
        String rawName = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().replace('\\', '/');
        String originalName = rawName.substring(rawName.lastIndexOf('/') + 1).trim();
        if (originalName.isEmpty()) {
            originalName = "file";
        }
        String ext = extensionOf(originalName);
        if (!ALLOWED_ATTACHMENT_EXTENSIONS.contains(ext)) {
            throw new BusinessException(400, "不支持的附件类型，仅允许图片或 pdf/doc/docx");
        }
        if (!matchesMagic(file, ext)) {
            throw new BusinessException(400, "文件内容与扩展名不匹配，请重新选择");
        }

        // 附件目录由 app.upload.dir 控制（默认 uploads/），与 /uploads/** 静态映射保持一致
        File base = new File(uploadDir);
        if (!base.isAbsolute()) {
            base = new File(System.getProperty("user.dir"), uploadDir);
        }
        File dirFile = new File(base, "attachments");
        if (!dirFile.exists() && !dirFile.mkdirs()) {
            throw new BusinessException(500, "附件目录创建失败");
        }
        // 落盘名与原始名解耦：UUID 命名，杜绝目录穿越、同名覆盖与路径可猜
        String savedName = UUID.randomUUID().toString().replace("-", "") + "." + ext;
        try {
            file.transferTo(new File(dirFile, savedName));
        } catch (Exception e) {
            throw new BusinessException(500, "文件保存失败");
        }
        MessageAttachment att = new MessageAttachment();
        // 原始文件名只入库用于展示，不参与路径拼接
        att.setFileName(originalName);
        att.setFileType(file.getContentType());
        att.setFilePath("uploads/attachments/" + savedName);
        att.setFileSize(file.getSize());
        return att;
    }

    /** 取小写扩展名，无扩展名返回空串。 */
    private static String extensionOf(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** 按扩展名校验文件头，拦截「改后缀」上传非预期内容。 */
    private static boolean matchesMagic(MultipartFile file, String ext) {
        byte[] head;
        try (InputStream in = file.getInputStream()) {
            head = in.readNBytes(16);
        } catch (IOException e) {
            return false;
        }
        return switch (ext) {
            case "jpg", "jpeg" -> startsWithAt(head, 0, 0xFF, 0xD8, 0xFF);
            case "png" -> startsWithAt(head, 0, 0x89, 0x50, 0x4E, 0x47);
            case "gif" -> startsWithAt(head, 0, 0x47, 0x49, 0x46, 0x38);
            case "bmp" -> startsWithAt(head, 0, 0x42, 0x4D);
            case "webp" -> startsWithAt(head, 0, 0x52, 0x49, 0x46, 0x46)
                    && startsWithAt(head, 8, 0x57, 0x45, 0x42, 0x50);
            case "pdf" -> startsWithAt(head, 0, 0x25, 0x50, 0x44, 0x46);
            case "doc" -> startsWithAt(head, 0, 0xD0, 0xCF, 0x11, 0xE0);
            case "docx" -> startsWithAt(head, 0, 0x50, 0x4B, 0x03, 0x04);
            default -> false;
        };
    }

    private static boolean startsWithAt(byte[] data, int offset, int... expected) {
        if (data.length < offset + expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if ((data[offset + i] & 0xFF) != expected[i]) {
                return false;
            }
        }
        return true;
    }

    private Conversation checkAccess(Long conversationId, Long userId) {
        Conversation c = conversationMapper.selectById(conversationId);
        if (c == null || (!userId.equals(c.getFamilyUserId()) && !userId.equals(c.getServiceUserId()))) {
            throw new BusinessException(403, "无权访问该会话");
        }
        return c;
    }

    private String normalizeType(String type) {
        String t = type == null ? "" : type.trim().toUpperCase();
        if (TYPE_CONSULT.equals(t) || TYPE_CAREGIVER.equals(t)) {
            return t;
        }
        throw new BusinessException(400, "不支持的会话类型：" + type);
    }

    private boolean isServiceRole(String role) {
        return "expert".equals(role) || "caregiver".equals(role) || "supervisor".equals(role);
    }

    /** 专家/陪护/主管对应的业务主键（expert.id 或 caregiver.id）。 */
    private Long resolveServiceId(String role, Long userId) {
        if ("expert".equals(role)) {
            Expert ex = expertMapper.selectOne(new LambdaQueryWrapper<Expert>()
                    .eq(Expert::getUserId, userId).last("LIMIT 1"));
            return ex != null ? ex.getId() : null;
        }
        Caregiver cg = careGiverMapper.selectOne(new LambdaQueryWrapper<Caregiver>()
                .eq(Caregiver::getUserId, userId).last("LIMIT 1"));
        return cg != null ? cg.getId() : null;
    }

    private Long resolveServiceIdByUser(String role, Long serviceUserId) {
        if ("expert".equals(role)) {
            Expert ex = expertMapper.selectOne(new LambdaQueryWrapper<Expert>()
                    .eq(Expert::getUserId, serviceUserId).last("LIMIT 1"));
            return ex != null ? ex.getId() : null;
        }
        Caregiver cg = careGiverMapper.selectOne(new LambdaQueryWrapper<Caregiver>()
                .eq(Caregiver::getUserId, serviceUserId).last("LIMIT 1"));
        return cg != null ? cg.getId() : null;
    }

    /** 服务方负责的老人。 */
    private List<Long> listMyElderIds(String role, Long myServiceId) {
        List<Long> elderIds = new ArrayList<>();
        if (myServiceId == null) {
            return elderIds;
        }
        if ("expert".equals(role)) {
            for (ElderExpert rel : elderExpertMapper.selectList(new LambdaQueryWrapper<ElderExpert>()
                    .eq(ElderExpert::getExpertId, myServiceId))) {
                if (rel.getElderId() != null) {
                    elderIds.add(rel.getElderId());
                }
            }
        } else {
            for (ElderCaregiver rel : elderCaregiverMapper.selectList(new LambdaQueryWrapper<ElderCaregiver>()
                    .eq(ElderCaregiver::getCaregiverId, myServiceId))) {
                if (rel.getElderId() != null) {
                    elderIds.add(rel.getElderId());
                }
            }
        }
        return elderIds;
    }

    private ElderFamily firstFamily(Long elderId) {
        if (elderId == null) {
            return null;
        }
        return elderFamilyMapper.selectOne(new LambdaQueryWrapper<ElderFamily>()
                .eq(ElderFamily::getElderId, elderId)
                .isNotNull(ElderFamily::getFamilyUserId)
                .last("LIMIT 1"));
    }

    private Long resolveFamilyUserId(Long elderId) {
        ElderFamily family = firstFamily(elderId);
        return family != null ? family.getFamilyUserId() : null;
    }

    private String peerKey(ChatPeerVO vo) {
        return vo.getType() + "-" + vo.getElderId() + "-" + vo.getPeerUserId();
    }

    /** 陪护职称在库里是英文编码（SENIOR_CAREGIVER 等），这里转成中文用于展示。 */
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

    /** 亲属关系编码转中文，用于「新建对话」联系人的副标题。 */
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

    private String joinNonBlank(String a, String b) {
        StringBuilder sb = new StringBuilder();
        if (a != null && !a.isBlank()) {
            sb.append(a);
        }
        if (b != null && !b.isBlank()) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(b);
        }
        return sb.toString();
    }
}
