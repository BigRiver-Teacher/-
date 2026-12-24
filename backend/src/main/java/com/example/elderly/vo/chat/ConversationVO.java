package com.example.elderly.vo.chat;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class ConversationVO {
    private Long id;
    private String type;
    private Long elderId;
    private String elderName;
    /** 对方姓名（当前用户为家属时是服务方，反之是家属） */
    private String peerName;
    private String peerRole;
    /** 对方账号ID，便于前端区分同名联系人 */
    private Long peerUserId;
    private String lastMessage;
    private LocalDateTime lastMessageTime;
    private Long unreadCount;
    /** OPEN / CLOSED，前端据此显示「已结束」标记 */
    private String status;
    private LocalDateTime createTime;
}
