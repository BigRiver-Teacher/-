package com.example.elderly.care;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import static com.example.elderly.care.CareAccess.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class CareNotices {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final CareSettings settings;

    List<Long> supervisors(long elder){
        return db.queryForList("""
            SELECT u.id FROM user u JOIN care_resident e ON e.community=u.community
            WHERE u.role='supervisor' AND u.deleted=0 AND u.status='active' AND u.community<>'' AND e.id=?
            """,Long.class,elder);
    }
    List<Long> admins(){return db.queryForList("SELECT id FROM user WHERE role IN ('admin','staff') AND status='active' AND deleted=0",Long.class);}
    void managers(long elder,String key,String title,String link,boolean includeAdmins){
        var users=new HashSet<>(supervisors(elder));
        if(includeAdmins||users.isEmpty()) users.addAll(admins());
        for(Long user:users) send(user,key,title,link);
    }
    void family(long elder,String key,String title,String link){
        for(Long user:db.queryForList("SELECT DISTINCT family_user_id FROM elder_family WHERE elder_id=? AND is_deleted=0 AND is_push=1 AND family_user_id IS NOT NULL",Long.class,elder))
            send(user,key,title,link);
    }
    void send(long user,String key,String title,String link){
        if(user==0)return;
        db.update("INSERT INTO care_delivery(user_id,event_key,title,content,link) VALUES(?,?,?,?,?) ON DUPLICATE KEY UPDATE id=id",user,key,title,"请打开工作中心查看进度",link);
        deliver(user,key);
    }
    private void deliver(long user,String key){
        var pending=db.queryForList("""
            SELECT id FROM care_delivery WHERE user_id=? AND event_key=? AND delivered_at IS NULL AND is_deleted=0
            AND attempts<4 AND (last_attempt IS NULL OR last_attempt<=DATE_SUB(NOW(),INTERVAL 1 MINUTE)) FOR UPDATE
            """,Long.class,user,key);
        if(pending.isEmpty())return;
        try {
            db.update("""
              INSERT INTO notification(user_id,event_key,title,content,type,link,create_time)
              SELECT user_id,event_key,title,content,'SYSTEM',link,NOW() FROM care_delivery
              WHERE user_id=? AND event_key=? AND delivered_at IS NULL AND is_deleted=0
              ON DUPLICATE KEY UPDATE id=notification.id
              """,user,key);
            db.update("UPDATE care_delivery SET delivered_at=NOW(), attempts=attempts+1 WHERE user_id=? AND event_key=? AND delivered_at IS NULL",user,key);
        } catch(org.springframework.dao.DataAccessException e) {
            log.warn("站内通知 {} 发送失败，将重试",key,e);
            db.update("UPDATE care_delivery SET attempts=attempts+1,last_attempt=NOW(),last_error=? WHERE user_id=? AND event_key=?",e.getClass().getSimpleName(),user,key);
        }
    }
    @Scheduled(fixedDelayString="${care.scan-ms:15000}")
    public void retry(){
        if(!settings.isEnabled())return;
        for(var row:db.queryForList("SELECT user_id,event_key FROM care_delivery WHERE delivered_at IS NULL AND is_deleted=0 AND attempts<4 AND (last_attempt IS NULL OR last_attempt<=DATE_SUB(NOW(),INTERVAL 1 MINUTE)) ORDER BY attempts,id LIMIT 100"))
            tx.executeWithoutResult(s->deliver(number(row,"user_id"),str(row,"event_key")));
    }
}
