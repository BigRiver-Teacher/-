package com.example.elderly.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.elderly.entity.Message;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
@Mapper
public interface MessageMapper extends BaseMapper<Message> {

    @Select({"<script>",
            "SELECT conversation_id AS conversationId, COUNT(*) AS unreadCount ",
            "FROM message WHERE conversation_id IN ",
            "<foreach collection='conversationIds' item='id' open='(' separator=',' close=')'>#{id}</foreach> ",
            "AND is_read = 0 AND sender_id != #{userId} GROUP BY conversation_id",
            "</script>"})
    List<UnreadCount> selectUnreadCounts(@Param("conversationIds") List<Long> conversationIds,
                                         @Param("userId") Long userId);

    class UnreadCount {
        private Long conversationId;
        private Long unreadCount;

        public Long getConversationId() { return conversationId; }
        public void setConversationId(Long conversationId) { this.conversationId = conversationId; }
        public Long getUnreadCount() { return unreadCount; }
        public void setUnreadCount(Long unreadCount) { this.unreadCount = unreadCount; }
    }
}
