package com.example.elderly.vo.chat;

import lombok.Data;

/**
 * 「新建对话」可选的对话对象。
 * 家属端返回专家/陪护；专家、陪护端返回其负责老人的家属账号。
 */
@Data
public class ChatPeerVO {
    /** 会话类型（CONSULT/CAREGIVER），用于回填创建请求 */
    private String type;
    private Long elderId;
    private String elderName;
    /** 对话对方账号ID（user.id）：家属发起时是服务方，服务方发起时是家属 */
    private Long peerUserId;
    private String peerName;
    private String peerRole;
    /** 服务方业务ID（expert.id / caregiver.id），服务方发起时可空 */
    private Long serviceId;
    /** 家属方账号ID，服务方发起时回传给后端 */
    private Long familyUserId;
    /** 展示用的补充说明，如职称/社区 */
    private String subtitle;
}
