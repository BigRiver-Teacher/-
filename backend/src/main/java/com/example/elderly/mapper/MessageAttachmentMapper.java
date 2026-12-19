package com.example.elderly.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.elderly.entity.MessageAttachment;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface MessageAttachmentMapper extends BaseMapper<MessageAttachment> {

    @Select({"<script>",
            "SELECT * FROM message_attachment WHERE conversation_id = #{conversationId} AND message_id IN ",
            "<foreach collection='messageIds' item='id' open='(' separator=',' close=')'>#{id}</foreach> ",
            "ORDER BY id",
            "</script>"})
    List<MessageAttachment> selectByMessageIds(@Param("conversationId") Long conversationId,
                                               @Param("messageIds") List<Long> messageIds);
}
