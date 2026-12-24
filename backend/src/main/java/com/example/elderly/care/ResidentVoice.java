package com.example.elderly.care;

import com.example.elderly.mapper.ElderMapper;
import com.example.elderly.service.SosService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.regex.Pattern;

import static com.example.elderly.care.CareAccess.*;

@Component
@RequiredArgsConstructor
class ResidentVoice {
    private final CareAccess access;
    private final ElderMapper elders;
    private final SosService sos;
    private final CareNotices notices;

    private static final Pattern URGENT = Pattern.compile("救命|紧急求助|需要急救|叫救护车|拨打一二零|拨打120|喘不上气|呼吸困难|无法呼吸|"
            + "胸口剧痛|胸痛|胸口(?:好|很|特别)?[疼痛]|大量出血|站不起来|站部起来|无法站立|起不来了|叫不醒|失去意识|昏倒|摔倒|跌倒|摔了一跤");
    private static final Pattern HEALTH = Pattern.compile("不舒服|身体不适|难受|头晕|(?:头|肚子)(?:好|很|特别)?[疼痛]|发烧|恶心|想吐|哪里疼|腿疼");
    private static final Pattern LIFE = Pattern.compile("送餐|送饭|送水|想吃饭|想喝水|饿了|打扫|清洁|做家务|收拾屋子|帮忙买菜");
    private static final Pattern SIMPLE_FALL = Pattern.compile("^(?:我)?(?:刚才|刚刚|刚)?(?:摔倒|跌倒|摔了一跤)(?:了)?$");

    static String classify(String text) {
        String value = text.replaceAll("[\\p{P}\\p{Z}\\s]", "").replaceAll("(?:没有|没|未)(?:摔倒|跌倒|昏倒|失去意识|呼吸困难)", "");
        if (URGENT.matcher(value).find()) return "URGENT";
        if (HEALTH.matcher(value).find()) return "HEALTH";
        if (LIFE.matcher(value).find()) return "LIFE";
        return "UNCLEAR";
    }

    Map<String, String> submit(CareAccess.Actor actor, long elder, String requestId, String raw) {
        String text = required(raw,240);
        String kind = classify(text);
        if (kind.equals("UNCLEAR")) return Map.of("kind",kind);
        var request = new CareRequests(access,actor.id(),required(requestId,64),"resident-voice");
        String prior = request.begin(elder + ":" + text);
        if (prior != null) return receipt(Long.parseLong(prior));
        long id = access.insert("""
            INSERT INTO resident_voice_request(user_id,elder_id,request_kind,transcript) VALUES(?,?,?,?)
            """,actor.id(),elder,kind,text);
        var person = elders.selectById(elder);
        allow(person != null);
        if (kind.equals("URGENT")) {
            // Link only an unqualified report of a fall to a recent unresolved fall at this home.
            // New severe symptoms or a different incident always have their own intake.
            long alert = 0;
            if (SIMPLE_FALL.matcher(text.replaceAll("[\\p{P}\\p{Z}\\s]", "")).matches()) {
                alert = number(access.find("""
                    SELECT id FROM alert WHERE elder_id=? AND is_deleted=0 AND alert_type='FALL'
                    AND workflow_node IN ('WAIT','VERIFY','HANDLE') AND arrived_at IS NULL
                    AND create_time >= DATE_SUB(NOW(), INTERVAL 2 MINUTE) ORDER BY id DESC LIMIT 1 FOR UPDATE
                    """,elder),"id");
            }
            if (alert == 0) alert = Long.parseLong(String.valueOf(sos.triggerResidentVoice(person).get("alertId")));
            else {
                var row = access.one("SELECT owner_user_id FROM alert WHERE id=?",alert);
                long owner = number(row,"owner_user_id");
                if (owner != 0) notices.send(owner,"voice:"+id,"老人补充了一次语音求助","/care/alerts?id="+alert);
                else notices.managers(elder,"voice:"+id,"待核实老人语音求助","/care/alerts?id="+alert,true);
            }
            access.db.update("UPDATE resident_voice_request SET alert_id=? WHERE id=?",alert,id);
        } else {
            var primary = access.primary(elder);
            long owner = number(primary,"user_id");
            String summary = kind.equals("HEALTH") ? "小夕 · 老人身体不适待核实" : "小夕 · 生活服务待调度";
            Long assigned = kind.equals("HEALTH") && owner != 0 ? owner : null;
            long task = access.insert("""
                INSERT INTO schedule_task(task_code,task_type,elder_id,elder_name,priority,task_status,
                    trigger_reson,handler_id,assigned_user_id,initiator_id,task_date)
                VALUES(?,'SCHEDULE',?,?,?,'pending',?,?,?,?,?)
                ""","VOICE-"+id,elder,person.getName(),kind.equals("HEALTH")?"important":"normal",
                summary,assigned,assigned,actor.id(),now().plusHours(1));
            access.db.update("UPDATE resident_voice_request SET task_id=? WHERE id=?",task,id);
            if (assigned != null) notices.send(assigned,"voice:"+id,summary,"/care/work");
            notices.managers(elder,"voice-manage:"+id,summary,"/care/work",false);
        }
        request.finish(id);
        return receipt(id);
    }

    private Map<String,String> receipt(long id) {
        var result = access.one("""
            SELECT v.request_kind,v.alert_id,v.task_id,a.business_source FROM resident_voice_request v
            LEFT JOIN alert a ON a.id=v.alert_id WHERE v.id=?
            """,id);
        return Map.of("id",Long.toString(id),"kind",str(result,"request_kind"),
            "alertId",str(result,"alert_id"),"taskId",str(result,"task_id"),
            "linked",Boolean.toString(result.get("alert_id")!=null && !"RESIDENT_VOICE".equals(result.get("business_source"))));
    }
}
