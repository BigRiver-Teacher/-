package com.example.elderly.care;

import com.example.elderly.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.*;
import java.util.*;
import static com.example.elderly.care.CareAccess.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class AlarmFlow implements WorkItem.Source {
    private final CareAccess access;
    private final JdbcTemplate db;
    private final CareNotices notices;
    private final CareSettings settings;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;
    private static final Map<String,String> LABEL=Map.of("WAIT","待接单","VERIFY","核实中","HANDLE","处置中","REVIEW","待复核","FOLLOW","待回访","CLOSED","已归档");
    private static final Map<String,String> PUBLIC=Map.of("WAIT","已受理","VERIFY","核实中","HANDLE","应急处置中","REVIEW","已处置","FOLLOW","已处置","CLOSED","已完成");
    static String link(long id){return "/care/alerts?id="+id;}
    private void logAction(long id,Actor a,String action,String node,String note){
        db.update("INSERT INTO alert_action_log(alert_id,actor_id,actor_name,action,node,note) VALUES(?,?,?,?,?,?)",
            id,a==null?null:a.id(),a==null?"系统":a.name(),action,node,note);
    }
    public void notifyAlert(long id) { notices.alertManagers(id); }
    public boolean enabled(){return settings.isEnabled();}

    @Transactional
    public void start(long id,long elder,String source,Long visitId){
        check(enabled(),"智慧照护流程未启用");
        var a=access.actor();access.require(a,elder);
        long owner=number(access.primary(elder),"user_id");
        var start=now();
        state(db.update("""
            UPDATE alert SET workflow_node='WAIT',business_source=?,owner_user_id=?,initiator_id=?,visit_id=?,
              response_due=?,level='high',create_time=? WHERE id=? AND elder_id=? AND workflow_node IS NULL AND is_deleted=0
            """,source,owner==0?null:owner,a.id(),visitId,start.plusMinutes(settings.getResponseMinutes()),start,id,elder)==1);
        logAction(id,a,"CREATE","WAIT",source);
        if(owner!=0){
            notices.send(owner,"alarm:"+id,"紧急告警待接单",link(id));
            logAction(id,null,"NOTIFY","WAIT","已按偏好处理主责护工通知");
        }
        if(owner==0 || notices.supervisors(elder).isEmpty()) escalate(id,elder,"WAIT",owner==0?"缺少有效主责护工":"未匹配社区主管",true);
        notices.family(elder,"alarm-family:"+id,"紧急求助已受理",link(id));
    }
    private void escalate(long id,long elder,String node,String reason,boolean fallback){
        if(db.update("UPDATE alert SET escalated_at=NOW() WHERE id=? AND escalated_at IS NULL",id)==1){
            logAction(id,null,"ESCALATE",node,reason);
            notices.managers(elder,"escalate:"+id,reason+"，请立即介入",link(id),fallback);
        }
    }
    @Scheduled(fixedDelayString="${care.scan-ms:15000}")
    public void scan(){
        if(!enabled())return;
        List<Long> candidates=db.queryForList("""
            SELECT a.id FROM alert a LEFT JOIN care_primary p ON p.elder_id=a.elder_id
            WHERE a.is_deleted=0 AND ((a.workflow_node NOT IN ('CLOSED','REVIEW') AND a.escalated_at IS NULL AND
             ((a.workflow_node='WAIT' AND a.response_due<=NOW()) OR p.user_id IS NULL OR p.user_id<>a.owner_user_id))
              OR (a.workflow_node='FOLLOW' AND a.follow_due<=NOW() AND a.follow_alerted IS NULL))
            """,Long.class);
        for(Long id:candidates){
            try{tx.executeWithoutResult(s->{
                var row=access.one("SELECT * FROM alert WHERE id=? AND is_deleted=0 FOR UPDATE",id);
                long elder=number(row,"elder_id");String node=str(row,"workflow_node");
                if(!Set.of("CLOSED","REVIEW").contains(node) && row.get("escalated_at")==null){
                    boolean invalid=number(access.primary(elder),"user_id")!=number(row,"owner_user_id");
                    if(invalid || (node.equals("WAIT") && !time(row,"response_due").isAfter(now())))
                        escalate(id,elder,node,invalid?"主责关系失效":"接单超时",invalid);
                }
                if(node.equals("FOLLOW") && db.update("UPDATE alert SET follow_alerted=NOW() WHERE id=? AND follow_due<=NOW() AND follow_alerted IS NULL",id)==1){
                    notices.managers(elder,"overdue:"+id,"回访已超时",link(id),false);logAction(id,null,"OVERDUE",node,"超过回访期限");
                }
            });}catch(Exception e){log.error("告警扫描失败，下轮重试 #{}",id,e);}
        }
    }
    public record Command(String action,String note,String severity,String expectedNode,Long visitId) {}

    @Transactional
    public void act(long id,Command cmd){
        var a=access.actor();var row=access.one("SELECT * FROM alert WHERE id=? AND workflow_node IS NOT NULL AND is_deleted=0 FOR UPDATE",id);
        long elder=number(row,"elder_id"),owner=number(row,"owner_user_id");
        access.require(a,elder);
        boolean worker=a.worker() && owner==a.id() && owner==number(access.primary(elder),"user_id");
        allow(worker||a.manager());
        String node=str(row,"workflow_node"), next=node, action=required(cmd.action(),24);
        String note=Objects.toString(cmd.note(),"").trim();check(note.length()<=1000,"说明最多1000字");
        state(!node.equals("CLOSED") && (cmd.expectedNode()==null||node.equals(cmd.expectedNode())));
        var at=now();
        if(node.equals("WAIT") && !time(row,"response_due").isAfter(at)) escalate(id,elder,node,"接单超时",false);
        switch(action){
            case "CONTACT","ARRIVE","ASSIST" -> {
                required(note,1000);
                if(action.equals("ARRIVE"))db.update("UPDATE alert SET arrived_at=COALESCE(arrived_at,?) WHERE id=?",at,id);
            }
            case "ACCEPT" -> {
                state(node.equals("WAIT")); next="VERIFY";
                db.update("UPDATE alert SET responded_at=?,handler_id=?,handler=? WHERE id=?",at,a.id(),a.name(),id);
            }
            case "FALSE_ALARM","FALL","EMERGENCY","UNREACHABLE" -> {
                state(node.equals("VERIFY"));required(note,1000);
                boolean wrong=action.equals("FALSE_ALARM");next=wrong?"REVIEW":"HANDLE";
                if(action.equals("FALL")) check(cmd.severity()!=null && Set.of("MILD","MODERATE","SEVERE").contains(cmd.severity()),"请选跌倒程度");
                if(action.equals("UNREACHABLE")){
                    escalate(id,elder,node,"无法联系老人",true);
                    if(row.get("escalated_at")!=null) notices.managers(elder,"unreachable:"+id,"紧急联络失败，请协助",link(id),true);
                }
                db.update("UPDATE alert SET verified_as=?,severity=?,resolved_by=?,resolved_at=?,handle_note=? WHERE id=?",
                    action,cmd.severity(),wrong?a.id():null,wrong?at:null,note,id);
                db.update("INSERT INTO alert_verification(alert_id,review_result,false_alarm_reason,reviewer_id) VALUES(?,?,?,?)",id,action,wrong?note:null,a.id());
            }
            case "RESOLVE" -> {
                state(node.equals("HANDLE"));next="REVIEW";required(note,1000);
                db.update("UPDATE alert SET resolved_at=?,resolved_by=?,handle_note=?,follow_due=? WHERE id=?",at,a.id(),note,at.plusHours(settings.getFollowHours()),id);
            }
            case "RETURN","APPROVE" -> {
                allow(a.manager() && a.id()!=number(row,"resolved_by"));state(node.equals("REVIEW"));required(note,1000);
                if(action.equals("RETURN")){
                    next="VERIFY";
                    db.update("UPDATE alert SET verified_as=NULL,severity=NULL,resolved_at=NULL,resolved_by=NULL,follow_due=NULL WHERE id=?",id);
                    notices.send(owner,"returned:"+id+":"+count(id),"告警退回，请重新核实",link(id));
                }else{
                    String conclusion=str(row,"verified_as");
                    next=conclusion.equals("FALSE_ALARM")?"CLOSED":"FOLLOW";
                    db.update("UPDATE alert SET reviewed_at=? WHERE id=?",at,id);
                    if(conclusion.equals("FALL")){
                        db.update("""
                            INSERT INTO fall_record(elder_id,elder_name,location,fall_time,cause,severity,treatment,handler_id,handler,alert_id,is_deleted)
                            SELECT elder_id,elder_name,location,alert_time,'已核实跌倒',severity,handle_note,resolved_by,
                            (SELECT real_name FROM user WHERE id=resolved_by),id,0 FROM alert WHERE id=?
                            """,id);
                        events.publishEvent(new CareChanged(elder));
                    }
                    if(next.equals("FOLLOW")){
                        db.update("""
                            INSERT INTO schedule_task(task_code,task_type,elder_id,elder_name,priority,task_status,trigger_reson,relate_alert_code,handler_id,assigned_user_id,task_date,business_type,business_id,initiator_id)
                            SELECT CONCAT('FOLLOW-',id),'FOLLOW',elder_id,elder_name,'important','pending','事件回访',CAST(id AS CHAR),owner_user_id,owner_user_id,follow_due,'FOLLOW',id,? FROM alert WHERE id=?
                            """,a.id(),id);
                        if(owner==0 || owner!=number(access.primary(elder),"user_id"))notices.managers(elder,"follow:"+id,"无有效主责，请安排回访",link(id),true);
                        else notices.send(owner,"follow:"+id,"请按时回访",link(id));
                    }
                }
            }
            case "FOLLOW" -> {
                state(node.equals("FOLLOW"));required(note,500);next="CLOSED";
                db.update("UPDATE alert SET followed_at=? WHERE id=?",at,id);
                state(db.update("UPDATE schedule_task SET task_status='completed',complete_time=?,handler=?,handler_id=?,handle_result=? WHERE business_type='FOLLOW' AND business_id=? AND task_status='pending'",at,a.name(),a.id(),note,id)==1);
            }
            case "LINK" -> {
                check(cmd.visitId()!=null,"请指定上门服务");
                state(db.update("UPDATE care_visit SET alert_id=? WHERE id=? AND elder_id=? AND (owner_user_id=? OR ?=1) AND alert_id IS NULL AND status NOT IN ('CANCELLED','TERMINATED')",id,cmd.visitId(),elder,a.id(),a.manager()?1:0)==1);
                state(db.update("UPDATE alert SET visit_id=? WHERE id=? AND visit_id IS NULL",cmd.visitId(),id)==1);
                note="关联服务 #"+cmd.visitId();
            }
            default -> throw new BusinessException(400,"未知操作");
        }
        if(!next.equals(node)){
            boolean closed=next.equals("CLOSED");
            state(db.update("UPDATE alert SET workflow_node=?,status=?,handle_time=? WHERE id=? AND workflow_node=?",next,closed?"resolved":"processing",closed?at:null,id,node)==1);
            db.update("UPDATE sos_record SET status=?,handler_id=?,handler_name=?,handle_time=? WHERE relate_alert_code=? AND is_deleted=0",closed?"RESOLVED":"RESPONDING",a.id(),a.name(),at,String.valueOf(id));
            if(next.equals("REVIEW"))notices.managers(elder,"review:"+id+":"+count(id),"告警处置待复核",link(id),a.manager());
            if(closed)notices.family(elder,"closed:"+id,"紧急事件已完成",link(id));
        }
        logAction(id,a,action,next,note);
    }
    private int count(long id){return db.queryForObject("SELECT COUNT(*) FROM alert_action_log WHERE alert_id=?",Integer.class,id);}

    public Map<String,Object> detail(long id){
        var a=access.actor();var row=access.one("SELECT * FROM alert WHERE id=? AND workflow_node IS NOT NULL AND is_deleted=0",id);
        long elder=number(row,"elder_id");access.require(a,elder);
        String node=str(row,"workflow_node");
        if(a.family())return Map.of("id",String.valueOf(id),"name",str(row,"elder_name"),"elderId",elder,"label",PUBLIC.get(node),"created",time(row,"create_time"));
        allow(a.manager() || (a.worker() && number(row,"owner_user_id")==a.id()));
        row.put("id",String.valueOf(id));row.put("label",LABEL.get(node));
        row.put("canReview",a.manager()&&number(row,"resolved_by")!=a.id());
        row.put("canAct",a.manager()||a.id()==number(access.primary(elder),"user_id"));
        if(Boolean.TRUE.equals(row.get("canAct")) && !node.equals("CLOSED")){
            row.put("contacts",db.queryForList("""
                SELECT DISTINCT family_name AS name,relationship,phone FROM elder_family
                WHERE elder_id=? AND is_deleted=0 AND is_emergency=1 AND TRIM(phone)<>''
                """,elder));
        }
        row.put("timeline",db.queryForList("SELECT actor_name,action,node,note,create_time FROM alert_action_log WHERE alert_id=? ORDER BY id",id));
        return row;
    }

    @Override public void collect(Actor a,Set<Long> ids,List<WorkItem> items){
        if(a.expert())return;
        var args=new ArrayList<Object>();args.add(a.id());
        var rows=db.queryForList("""
            SELECT a.id,a.elder_id,a.owner_user_id,a.elder_name,a.workflow_node,a.escalated_at,a.resolved_by,a.handler_id,
                   a.follow_alerted,a.follow_due,a.response_due,a.resolved_at,a.create_time,a.initiator_id,p.user_id AS primary_user,
            EXISTS(SELECT 1 FROM alert_action_log l WHERE l.alert_id=a.id AND l.actor_id=? AND l.action<>'CREATE') AS acted
            FROM alert a LEFT JOIN care_primary p ON p.elder_id=a.elder_id WHERE a.workflow_node IS NOT NULL AND a.is_deleted=0
            """+" AND a.elder_id IN ("+access.residentSql(a,args)+")",args.toArray());
        for(var row:rows){
            long elder=number(row,"elder_id"),owner=number(row,"owner_user_id");if(!ids.contains(elder))continue;
            if(a.worker()&&owner!=a.id())continue;
            String node=str(row,"workflow_node");boolean active=!node.equals("CLOSED");
            boolean backup=owner==0||owner!=number(row,"primary_user")||row.get("escalated_at")!=null;
            boolean todo=active&&!a.family()&&(node.equals("REVIEW")?a.manager()&&number(row,"resolved_by")!=a.id():
                (a.worker()&&owner==number(row,"primary_user")) || (a.manager()&&(backup||row.get("follow_alerted")!=null||number(row,"handler_id")==a.id())));
            boolean follow=node.equals("FOLLOW");
            var due=follow?time(row,"follow_due"):node.equals("WAIT")?time(row,"response_due"):null;
            items.add(WorkItem.of("ALERT",row.get("id"),elder,str(row,"elder_name"),a.family()?"PROGRESS":node,
                a.family()?PUBLIC.get(node):LABEL.get(node)+(row.get("escalated_at")!=null?" · 已升级":""),
                follow&&!a.family()?time(row,"resolved_at"):time(row,"create_time"),a.family()?null:due,todo&&!follow,"",todo,
                number(row,"initiator_id")==a.id(),true,Boolean.TRUE.equals(row.get("acted"))||number(row,"acted")==1));
        }
    }
}
