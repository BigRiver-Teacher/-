package com.example.elderly.controller;

import com.example.elderly.common.Result;
import com.example.elderly.entity.Conversation;
import com.example.elderly.entity.Message;
import com.example.elderly.service.AdminChatService;
import com.example.elderly.util.SecurityUtil;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 管理员对话监管：只读查看全部会话（专家↔家属/老人）与消息流。
 */
@Tag(name = "管理员对话监管")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin/chat")
public class AdminChatController {

    private final AdminChatService adminChatService;

    /** 全部会话列表（不限登录人，按最后消息时间倒序） */
    @GetMapping("/conversations")
    public Result<List<Conversation>> conversations() {
        return Result.success(adminChatService.listConversations(SecurityUtil.getLoginUserId()));
    }

    /** 某会话的消息流（含附件） */
    @GetMapping("/conversations/{id}/messages")
    public Result<List<Message>> messages(@PathVariable Long id) {
        return Result.success(adminChatService.listMessages(SecurityUtil.getLoginUserId(), id));
    }
}
