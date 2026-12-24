package com.example.elderly.care;

import com.example.elderly.common.AlertLevelEnum;
import com.example.elderly.service.PreferenceService;
import com.example.elderly.service.notice.ExternalOutbox;
import com.example.elderly.service.notice.NotificationPolicy;
import com.example.elderly.service.notice.NotificationPolicy.Event;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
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
    private final PreferenceService preferences;
    private final ExternalOutbox external;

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
            route(user,key,title,link,elder);
    }
    void familyProgress(long elder,String key,String title,String body,String link){
        var event = new Event("告警处置","urgent",body,Map.of("内容",body));
        for(Long user:db.queryForList("SELECT DISTINCT family_user_id FROM elder_family WHERE elder_id=? AND is_deleted=0 AND is_push=1 AND family_user_id IS NOT NULL",Long.class,elder))
            deliverEvent(user,key,title,link,elder,event,"SYSTEM","CARE");
    }
    void send(long user,String key,String title,String link){
        route(user,key,title,link,null);
    }

    void alertManagers(long id) {
        for (Long user:admins()) route(user,"alert:"+id,"收到新告警","/home/alert/list?id="+id,null);
    }

    private void route(long user,String key,String title,String link, Long familyElder){
        if (user == 0) return;
        String[] parts = key.split(":");
        var event = switch (parts[0]) {
            case "alarm", "alarm-family", "escalate", "unreachable", "alert" -> alertEvent(Long.parseLong(parts[1]),title);
            case "follow", "overdue" -> new Event("回访提醒","important",title,Map.of("内容",title));
            case "case" -> new Event("照护计划","important",title,Map.of("内容",title));
            case "camera" -> new Event("设备离线","important",title,Map.of("内容",title));
            case "review", "returned", "closed", "progress" -> new Event("告警处置","important",title,Map.of("内容",title));
            case "risk" -> new Event("风险复核","important",title,Map.of("内容",title));
            default -> new Event("上门服务","important",title,Map.of("内容",title));
        };
        deliverEvent(user,key,title,link,familyElder,event,"SYSTEM",parts[0].equals("alert")?"BUSINESS":"CARE");
    }

    @Transactional
    public void sos(long user, long alert) {
        String title = "一键呼救告警";
        deliverEvent(user, "sos:" + alert, title, "/caregiver/alert", null, alertEvent(alert, title), "ALERT", "BUSINESS");
    }

    private Event alertEvent(long id,String title) {
        return db.queryForObject("""
                SELECT alert_type,level,elder_name,location,alert_time,description,suggested_action FROM alert WHERE id=?
                """, (r,n) -> {
            String scene = NotificationPolicy.scene(r.getString("alert_type"));
            String name = Objects.toString(r.getString("elder_name"),"未提供");
            String location = Objects.toString(r.getString("location"),"未提供");
            var level = AlertLevelEnum.require(r.getString("level")).name().toLowerCase(Locale.ROOT);
            return new Event(scene,level,scene+" · "+title+"，请进入系统查看详情",Map.of(
                    "老人姓名",name,"elderName",name,"位置",location,"location",location,"告警类型",scene,
                    "时间",Objects.toString(r.getString("alert_time"),"未提供"),"内容",title,
                    "告警描述",Objects.toString(r.getString("description"),"未提供"),
                    "建议措施",Objects.toString(r.getString("suggested_action"),"请核实情况")));
        },id);
    }

    @Transactional
    public void business(long user, String title, String content, String type, String link) {
        boolean sos = "ALERT".equals(type);
        String scene = sos ? "SOS紧急呼叫" : "CHAT".equals(type) ? "聊天消息" : "排班审批";
        var event = new Event(scene,sos?"urgent":"normal",content,Map.of("内容",content));
        deliverEvent(user,"business:"+UUID.randomUUID(),title,link,null,event,type,"BUSINESS");
    }

    private void deliverEvent(long user, String key, String title, String link, Long familyElder,
                              Event event, String type, String source) {
        var decision = NotificationPolicy.decide(preferences.getConfig(),event,now());
        if (decision.due()==null) return; // All-day silence in a legacy configuration.
        for (String channel:decision.channels()) {
            if (!channel.equals("app")) {
                external.enqueue(key,user,familyElder,event.variables().get("老人姓名"),event.scene(),
                        channel,decision.content(),decision.due(),source);
                continue;
            }
            db.update("""
                INSERT INTO care_delivery(user_id,event_key,title,content,link,due_at,notice_type,source_kind,recipient_elder,scene,notice_level)
                VALUES(?,?,?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE id=id
                """,user,key,title,decision.content(),link,decision.due(),type,source,familyElder,event.scene(),event.level());
            deliver(user,key);
        }
    }

    private static final String DUE = """
        delivered_at IS NULL AND is_deleted=0 AND attempts<4 AND (due_at IS NULL OR due_at<=NOW())
        AND (last_attempt IS NULL OR last_attempt<=DATE_SUB(NOW(),INTERVAL 1 MINUTE))
        """;
    private void deliver(long user,String key){
        var pending=db.queryForList("SELECT id FROM care_delivery WHERE user_id=? AND event_key=? AND "+DUE+" FOR UPDATE",Long.class,user,key);
        if(pending.isEmpty())return;
        try {
            int count=db.update("""
              INSERT INTO notification(user_id,event_key,title,content,type,link,create_time)
              SELECT d.user_id,d.event_key,d.title,d.content,COALESCE(d.notice_type,'SYSTEM'),d.link,NOW()
              FROM care_delivery d JOIN user u ON d.user_id=u.id AND u.status='active' AND u.deleted=0
              WHERE d.id=? AND (d.event_key NOT LIKE 'alarm:%' OR EXISTS(SELECT 1 FROM alert a WHERE a.id=SUBSTRING_INDEX(SUBSTRING_INDEX(d.event_key,':',2),':',-1) AND a.owner_user_id=d.user_id AND a.workflow_node='WAIT' AND d.event_key=CONCAT('alarm:',a.id,IF(a.dispatch_version=1,'',CONCAT(':',a.dispatch_version)))))
                AND (d.event_key NOT LIKE 'plan:%' OR EXISTS(SELECT 1 FROM care_visit v WHERE v.id=SUBSTRING_INDEX(SUBSTRING_INDEX(d.event_key,':',2),':',-1) AND v.owner_user_id=d.user_id AND v.status NOT IN ('CANCELLED','TERMINATED')))
                AND (d.recipient_elder IS NULL OR EXISTS(SELECT 1 FROM elder_family f
                WHERE f.elder_id=d.recipient_elder AND f.family_user_id=d.user_id AND f.is_deleted=0 AND f.is_push=1))
              ON DUPLICATE KEY UPDATE id=notification.id
              """,pending.get(0));
            if(count==0) {
                db.update("UPDATE care_delivery SET attempts=4,last_attempt=NOW(),last_error='接收账号或授权已失效' WHERE id=?",pending.get(0));
                return;
            }
            db.update("UPDATE care_delivery SET delivered_at=NOW(),last_attempt=NOW(),attempts=attempts+1 WHERE id=?",pending.get(0));
        } catch(org.springframework.dao.DataAccessException e) {
            log.warn("站内通知 {} 发送失败，将重试",key);
            db.update("UPDATE care_delivery SET attempts=attempts+1,last_attempt=NOW(),last_error=? WHERE id=?",e.getClass().getSimpleName(),pending.get(0));
        }
    }
    @Scheduled(fixedDelayString="${care.scan-ms:15000}")
    public void retry(){
        for(var row:db.queryForList("SELECT user_id,event_key FROM care_delivery WHERE "+DUE+
                " AND (? OR source_kind='BUSINESS') ORDER BY attempts,id LIMIT 100",settings.isEnabled()))
            tx.executeWithoutResult(s->deliver(number(row,"user_id"),str(row,"event_key")));
    }
}
