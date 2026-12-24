package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.elderly.entity.Notification;
import com.example.elderly.mapper.NotificationMapper;
import com.example.elderly.service.NotificationService;
import com.example.elderly.vo.NotificationVO;
import com.example.elderly.vo.PageVO;
import jakarta.annotation.Resource;

import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Collectors;

@Service
public class NotificationServiceImpl implements NotificationService {
    @Resource private NotificationMapper notificationMapper;
    @Resource private org.springframework.jdbc.core.JdbcTemplate db;

    @Override
    @org.springframework.transaction.annotation.Transactional
    public int publish(com.example.elderly.dto.NotificationPublishDTO dto, Long senderId) {
        if (!List.of("all","family","admin","staff","caregiver","expert","supervisor","elder").contains(dto.getTarget())
                || !List.of("system","warning","notice").contains(dto.getType()))
            throw new com.example.elderly.common.exception.BusinessException(400,"通知范围或类型无效");
        String type=switch(dto.getType()){case "warning" -> "ALERT";case "notice" -> "REMINDER";default -> "SYSTEM";};
        int count=db.update("""
            INSERT INTO notification(user_id,title,content,type,`read`,create_time)
            SELECT id,?,?,?,0,NOW() FROM user WHERE deleted=0 AND status='active'
            AND role IN ('admin','staff','expert','supervisor','caregiver','elder')
            AND (?='all' OR role=? OR (?='family' AND role='elder' AND id IN
              (SELECT family_user_id FROM elder_family WHERE is_deleted=0)))
            """,dto.getTitle(),dto.getContent(),type,dto.getTarget(),dto.getTarget(),dto.getTarget());
        db.update("INSERT INTO notification_publication(publisher_id,title,kind,target,recipients,result) VALUES(?,?,?,?,?,?)",
                senderId,dto.getTitle(),dto.getType(),dto.getTarget(),count,count>0?"SENT":"EMPTY");
        return count;
    }
    @Override
    public PageVO<NotificationVO> listNotification(Long userId, Integer pageNum, Integer pageSize) {
        Page<Notification> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<Notification> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Notification::getUserId,userId)
                .orderByDesc(Notification::getCreateTime).orderByDesc(Notification::getId);
        Page<Notification> dataPage = notificationMapper.selectPage(page, wrapper);
        List<NotificationVO> voList = dataPage.getRecords().stream().map(item -> {
            NotificationVO vo = new NotificationVO();
            vo.setId(item.getId());
            vo.setTitle(item.getTitle());
            vo.setContent(item.getContent());
            vo.setType(item.getType());
            vo.setTime(item.getCreateTime());
            vo.setRead(item.getRead());
            vo.setLink(item.getLink());
            return vo;
        }).collect(Collectors.toList());
        return new PageVO<>(dataPage.getTotal(),voList);
    }

    @Override
    public Long getUnReadCount(Long userId) {

        return notificationMapper.countUnRead(userId);
    }

    @Override
    public void markRead(Long id, Long userId) {
        LambdaUpdateWrapper<Notification> update = new LambdaUpdateWrapper<>();
        update.eq(Notification::getId,id)
                .eq(Notification::getUserId,userId)
                .set(Notification::getRead,true);
        notificationMapper.update(null,update);
    }

    @Override
    public void markAllRead(Long userId) {
        LambdaUpdateWrapper<Notification> update = new LambdaUpdateWrapper<>();
        update.eq(Notification::getUserId,userId)
                .set(Notification::getRead,true);
        notificationMapper.update(null,update);
    }
}
