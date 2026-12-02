package com.example.elderly.dto.chat;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class ChatCreateConversationDTO {
    /** 会话类型：CONSULT 专家咨询 / CAREGIVER 联系陪护 */
    @NotBlank(message = "会话类型不能为空")
    private String type;
    @NotNull(message = "老人ID不能为空")
    private Long elderId;
    /**
     * 服务方账号ID（user.id）。
     * 家属端发起时必填；专家/陪护等从服务方发起时留空即可，后端按登录账号自动补齐。
     */
    private Long serviceUserId;
    /**
     * 家属方账号ID（user.id）。
     * 仅在服务方发起会话时需要；不传则后端按 elder_family 关系自动推断。
     */
    private Long familyUserId;
    /** 服务方业务ID（expert.id / caregiver.id），用于审计展示，可空 */
    private Long serviceId;
}
