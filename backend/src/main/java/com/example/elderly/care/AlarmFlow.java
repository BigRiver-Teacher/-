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
    private final DispatchLocation location;
    private static final Map<String,String> LABEL=Map.of("WAIT","待接单","VERIFY","核实中","HANDLE","处置中","REVIEW","待复核","FOLLOW","待回访","CLOSED","已归档");
    private static final Map<String,String> PUBLIC=Map.of("WAIT","已受理","VERIFY","核实中","HANDLE","应急处置中","REVIEW","已处置","FOLLOW","已处置","CLOSED","已完成");
    static String link(long id){return "/care/alerts?id="+id;}
    private void logAction(long id,Actor a,String action,String node,String note){
        String text=switch(action){
            case "CREATE" -> switch(note){case "CAMERA","AI"->"居住区域检测到疑似跌倒，正在核实";case "SAMPLE"->"样例分析 · 疑似跌倒，正在核实";default->"已收到求助，正在联系值班人员";};
            case "ACCEPT" -> a.name()+" 已接单";
            case "DEPART" -> "陪护人员已出发";
            case "ETA" -> "预计到达时间已更新";
            case "ARRIVE" -> "陪护人员已到场";
            case "TRANSFER","DECLINE" -> "正在重新安排陪护人员";
            case "TAKEOVER" -> "主管正在跟进";
            case "FALL" -> "现场已核实发生跌倒";
            case "UNREACHABLE" -> "暂未取得联系，已请求协助核实";
            case "HANDOVER" -> "已登记现场交接或安全结论";
            case "RESOLVE" -> "现场处置已提交复核";
            case "APPROVE" -> node.equals("CLOSED")?"经核实未发生跌倒":"复核完成，已安排回访";
            case "FOLLOW" -> "已完成回访，应急已完成";
            case "RETRY" -> "暂未取得联系，将再次回访";
            default -> null;
        };
        db.update("""
            INSERT INTO alert_action_log(alert_id,actor_id,actor_name,action,node,note,public_text,dispatch_version,eta)
            SELECT id,?,?,?,?,?,?,dispatch_version,eta FROM alert WHERE id=?
            """,a==null?null:a.id(),a==null?"系统":a.name(),action,node,note,text,id);
    }
    public void notifyAlert(long id) { notices.alertManagers(id); }
    public boolean enabled(){return settings.isEnabled();}

    @Transactional
    public void start(long id,long elder,String source,Long visitId){
        check(enabled(),"智慧照护流程未启用");
        var a=access.actor();access.require(a,elder);
        start(id,elder,source,visitId,a);
    }
    void start(long id,long elder,String source,Long visitId,Actor a){
        check(enabled(),"智慧照护流程未启用");
        var start=now();
        var options=access.available(elder,start,start.plusSeconds(1));
        boolean residentSource="RESIDENT_SOS".equals(source) || "RESIDENT_VOICE".equals(source);
        long owner=options.stream().filter(r->number(r,"is_primary")==1 || (!residentSource && number(r,"scheduled")==1))
            .mapToLong(r->number(r,"user_id")).findFirst().orElse(0);
        if(a!=null && a.worker() && visitId!=null)owner=a.id();
        state(db.update("""
            UPDATE alert SET workflow_node='WAIT',business_source=?,owner_user_id=?,initiator_id=?,visit_id=?,
              dispatch_at=NOW(),response_due=?,level='high',create_time=? WHERE id=? AND elder_id=? AND workflow_node IS NULL AND is_deleted=0
            """,source,owner==0?null:owner,a==null?null:a.id(),visitId,start.plusMinutes(settings.getResponseMinutes()),start,id,elder)==1);
        logAction(id,a,"CREATE","WAIT",source);
        if(owner!=0){
            notices.send(owner,"alarm:"+id,"紧急告警待接单",link(id));
            logAction(id,null,"NOTIFY","WAIT","已按偏好处理主责护工通知");
        }
        if(owner==0 || notices.supervisors(elder).isEmpty()) escalate(id,elder,"WAIT",owner==0?"缺少有效主责护工":"未匹配社区主管",true);
        notices.family(elder,"alarm-family:"+id,"紧急求助已受理",link(id));
    }
    private void escalate(long id,long elder,String node,String reason,boolean fallback){
        escalate(id,elder,node,reason,fallback,"OWNER");
    }
    private void escalate(long id,long elder,String node,String reason,boolean fallback,String stage){
        long version=number(access.one("SELECT dispatch_version FROM alert WHERE id=? FOR UPDATE",id),"dispatch_version");
        if(!access.find("SELECT 1 FROM care_escalation WHERE alert_id=? AND version=? AND stage=?",id,version,stage).isEmpty())return;
        db.update("INSERT INTO care_escalation(alert_id,version,stage,reason) VALUES(?,?,?,?)",id,version,stage,reason);
        db.update("UPDATE alert SET escalated_at=COALESCE(escalated_at,NOW()) WHERE id=?",id);
        logAction(id,null,"ESCALATE",node,reason);
        String key="escalate:"+id+(version==1 && stage.equals("OWNER")?"":":"+version+":"+stage);
        notices.managers(elder,key,reason+"，请立即介入",link(id),fallback);
    }
    @Scheduled(fixedDelayString="${care.scan-ms:15000}")
    public void scan(){
        if(!enabled())return;
        var candidates=db.queryForList("""
            SELECT id FROM alert WHERE is_deleted=0 AND workflow_node<>'CLOSED' AND (
             workflow_node='WAIT' OR eta<=NOW() OR escalated_at IS NOT NULL OR follow_due<=NOW()
             OR NOT EXISTS(SELECT 1 FROM care_active_relation r WHERE r.elder_id=alert.elder_id AND r.user_id=alert.owner_user_id))
            """,Long.class);
        for(long id:candidates){
            try{tx.executeWithoutResult(s->{
                var row=access.one("SELECT * FROM alert WHERE id=? AND is_deleted=0 FOR UPDATE",id);
                long elder=number(row,"elder_id"),version=number(row,"dispatch_version");String node=str(row,"workflow_node");
                if(node.equals("CLOSED"))return;
                var at=now();
                if(!node.equals("REVIEW") && access.find("SELECT 1 FROM care_active_relation WHERE elder_id=? AND user_id=?",elder,row.get("owner_user_id")).isEmpty())
                    escalate(id,elder,node,"无有效响应人",true);
                if(node.equals("WAIT")){
                    if(!time(row,"response_due").isAfter(at))escalate(id,elder,node,"接单超时",false,"RESPONSE");
                    else if(row.get("dispatch_at")!=null && time(row,"dispatch_at").plusSeconds(30).isBefore(at) && row.get("owner_user_id")!=null &&
                        access.find("SELECT 1 FROM care_receipt WHERE alert_id=? AND version=? AND user_id=?",id,version,row.get("owner_user_id")).isEmpty())
                        escalate(id,elder,node,"未收到页面回执，请人工联络",false,"OFFLINE");
                }
                if(row.get("eta")!=null && row.get("arrived_at")==null && !time(row,"eta").isAfter(at))
                    escalate(id,elder,node,"预计时间已过，尚未确认到场",true,"ARRIVAL");
                if(!access.find("SELECT 1 FROM care_escalation WHERE alert_id=? AND version=? AND handled_at IS NULL AND created<=?",id,version,at.minusMinutes(settings.getResponseMinutes())).isEmpty())
                    escalate(id,elder,node,"主管尚未响应，已上报值班管理员",true,"ADMIN");
                if(db.update("UPDATE alert SET follow_alerted=NOW() WHERE id=? AND follow_due<=NOW() AND follow_alerted IS NULL",id)==1){
                    notices.managers(elder,"overdue:"+id,"回访已超时",link(id),false);logAction(id,null,"OVERDUE",node,"超过回访期限");
                }
            });}catch(Exception e){log.error("告警扫描失败，下轮重试 #{}",id,e);}
        }
    }
    public record Command(String action,String note,String severity,String expectedNode,Long visitId,
        Integer expectedVersion,String requestId,Long ownerUserId,Integer etaMinutes,Boolean depart,LocalDateTime retryAt) {
        public Command(String action,String note,String severity,String node,Long visit){this(action,note,severity,node,visit,null,null,null,null,null,null);}
    }

    @Transactional
    public void act(long id,Command cmd){
        var a=access.actor();var row=access.one("SELECT * FROM alert WHERE id=? AND workflow_node IS NOT NULL AND is_deleted=0 FOR UPDATE",id);
        long elder=number(row,"elder_id"),owner=number(row,"owner_user_id");
        access.require(a,elder);
        boolean worker=a.worker() && owner==a.id();
        allow(worker||a.manager());
        String node=str(row,"workflow_node"), next=node, action=required(cmd.action(),24);
        String note=Objects.toString(cmd.note(),"").trim();check(note.length()<=1000,"说明最多1000字");
        var request=new CareRequests(access,a.id(),cmd.requestId(),"alert:"+id);
        if(request.begin(cmd)!=null)return;
        long version=number(row,"dispatch_version");
        state(cmd.expectedVersion()==null ? version<=1 : cmd.expectedVersion()==version);
        state(!node.equals("CLOSED") && (cmd.expectedNode()==null||node.equals(cmd.expectedNode())));
        var at=now();
        if(node.equals("WAIT") && !time(row,"response_due").isAfter(at)) escalate(id,elder,node,"接单超时",false,"RESPONSE");
        switch(action){
            case "CONTACT","ASSIST" -> required(note,1000);
            case "TAKEOVER" -> {
                allow(a.privileged());required(note,500);
                db.update("UPDATE alert SET transition_user=? WHERE id=?",a.id(),id);
                db.update("UPDATE care_escalation SET handled_at=NOW(),handled_by=? WHERE alert_id=? AND version=? AND handled_at IS NULL",a.id(),id,version);
            }
            case "TRANSFER","DECLINE" -> {
                boolean decline=action.equals("DECLINE");allow(decline?worker:a.privileged());
                state(Set.of("WAIT","VERIFY","HANDLE").contains(node));
                long target=decline?0:Objects.requireNonNullElse(cmd.ownerUserId(),0L);
                if(!decline)check(target!=owner && access.available(elder,at,at.plusSeconds(1)).stream().anyMatch(x->number(x,"user_id")==target),"请选择本社区在岗且有服务关系的其他护工");
                access.dispatch("ALERT",id,version+1,owner,target,a,note);
                db.update("""
                    UPDATE alert SET owner_user_id=?,dispatch_version=dispatch_version+1,dispatch_at=?,response_due=?,
                    responded_at=NULL,departed_at=NULL,eta=NULL,eta_updated_at=NULL,arrived_at=NULL,handler=NULL,handler_id=NULL,escalated_at=NULL,
                    handover_at=NULL,handover_note=NULL,transition_user=? WHERE id=?
                    """,decline?null:target,at,at.plusMinutes(settings.getResponseMinutes()),decline?null:a.id(),id);
                next="WAIT";
                if(decline)escalate(id,elder,next,"护工请求改派",true);
                else notices.send(target,"alarm:"+id+":"+(version+1),"紧急告警已改派给您",link(id));
            }
            case "ACCEPT","DEPART","ETA","ARRIVE" -> {
                allow(worker);
                boolean accept=action.equals("ACCEPT"),arrive=action.equals("ARRIVE") || (accept && Integer.valueOf(0).equals(cmd.etaMinutes()));
                state((accept?node.equals("WAIT"):Set.of("VERIFY","HANDLE").contains(node)) && row.get("arrived_at")==null);
                boolean depart=action.equals("DEPART") || (accept && Boolean.TRUE.equals(cmd.depart()));
                state(!depart || row.get("departed_at")==null);
                Integer mins=cmd.etaMinutes();
                if(action.equals("ETA"))check(mins!=null && mins>0,"请明确预计到达分钟数");
                check(arrive || mins==null || mins>0 && mins<=1440,"预计到达须在1至1440分钟内");
                var eta=arrive?null:mins!=null?at.plusMinutes(mins):action.equals("DEPART")?time(row,"eta"):null;
                if(accept){
                    next="VERIFY";
                    db.update("UPDATE alert SET responded_at=?,handler_id=?,handler=?,transition_user=NULL WHERE id=?",at,a.id(),a.name(),id);
                    if(mins==null){
                        if(note.isBlank()) note="未提供抵达时间，请主管协助核实";
                        escalate(id,elder,next,"预计到场时间尚未确认",false,"ETA_PENDING");
                    }
                }
                var etaUpdatedAt=eta==null?null:mins!=null?at:time(row,"eta_updated_at");
                db.update("UPDATE alert SET eta=?,eta_updated_at=?,departed_at=COALESCE(departed_at,?),arrived_at=? WHERE id=?",
                    eta,etaUpdatedAt,depart?at:null,arrive?at:null,id);
                if(arrive)location.clear(id);
                if(accept && (depart||arrive)){
                    logAction(id,a,action,next,note);action=arrive?"ARRIVE":"DEPART";
                }
            }
            case "HANDOVER" -> {
                state(node.equals("HANDLE") && !"UNREACHABLE".equals(row.get("verified_as")));
                check(row.get("arrived_at")!=null,"请先确认到场并记录现场核实结果");
                db.update("UPDATE alert SET handover_at=?,handover_note=? WHERE id=?",at,required(note,1000),id);
            }
            case "RETRY" -> {
                state(node.equals("FOLLOW"));required(note,500);
                check(cmd.retryAt()!=null && cmd.retryAt().isAfter(at),"请指定下一次联系时间");
                db.update("UPDATE alert SET follow_due=?,follow_alerted=NULL WHERE id=?",cmd.retryAt(),id);
                db.update("UPDATE schedule_task SET task_date=? WHERE business_type='FOLLOW' AND business_id=?",cmd.retryAt(),id);
            }
            case "FALSE_ALARM","FALL","EMERGENCY","UNREACHABLE" -> {
                state(node.equals("VERIFY") || node.equals("HANDLE") && "UNREACHABLE".equals(row.get("verified_as")) && !action.equals("UNREACHABLE"));required(note,1000);
                boolean wrong=action.equals("FALSE_ALARM");next=wrong?"REVIEW":"HANDLE";
                if(action.equals("FALL")) check(cmd.severity()!=null && Set.of("PENDING","MILD","MODERATE","SEVERE").contains(cmd.severity()),"请选跌倒程度");
                if(action.equals("UNREACHABLE")){
                    escalate(id,elder,node,"无法联系老人",true,"CONTACT");
                    if(row.get("escalated_at")!=null) notices.managers(elder,"unreachable:"+id,"紧急联络失败，请协助",link(id),true);
                }
                db.update("UPDATE alert SET verified_as=?,severity=?,resolved_by=?,resolved_at=?,handle_note=? WHERE id=?",
                    action,cmd.severity(),wrong?a.id():null,wrong?at:null,note,id);
                db.update("INSERT INTO alert_verification(alert_id,review_result,false_alarm_reason,reviewer_id) VALUES(?,?,?,?)",id,action,wrong?note:null,a.id());
            }
            case "RESOLVE" -> {
                state(node.equals("HANDLE"));
                check(!"UNREACHABLE".equals(row.get("verified_as")) && row.get("handover_at")!=null,"请先补充核实并记录交接或安全结论");
                next="REVIEW";required(note,1000);
                db.update("UPDATE alert SET resolved_at=?,resolved_by=?,handle_note=?,follow_due=? WHERE id=?",at,a.id(),note,at.plusHours(settings.getFollowHours()),id);
            }
            case "RETURN","APPROVE" -> {
                allow(a.manager() && a.id()!=number(row,"resolved_by"));state(node.equals("REVIEW"));required(note,1000);
                if(action.equals("RETURN")){
                    next="VERIFY";
                    db.update("UPDATE alert SET verified_as=NULL,severity=NULL,resolved_at=NULL,resolved_by=NULL,handover_at=NULL,handover_note=NULL,follow_due=NULL WHERE id=?",id);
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
                        if(owner==0)notices.managers(elder,"follow:"+id,"无有效主责，请安排回访",link(id),true);
                        else notices.send(owner,"follow:"+id,"请按时回访",link(id));
                        var existingCase=access.find("SELECT id FROM care_case WHERE alert_id=?",id);
                        if(existingCase.isEmpty()){
                            long caseId=access.insert("INSERT INTO care_case(alert_id,elder_id,owner_id,advice_status,material_status,state) VALUES(?,?,?,'PENDING','PENDING','DRAFT')",id,elder,owner);
                            db.update("INSERT INTO care_case_log(case_id,actor_id,actor_name,action,version,note,public_to_family) VALUES(?,?,?,?,0,?,1)",caseId,a.id(),a.name(),"OPEN","事件已进入后续照护跟进");
                        }
                    }
                }
            }
            case "FOLLOW" -> {
                state(node.equals("FOLLOW"));required(note,500);next="CLOSED";
                db.update("UPDATE alert SET followed_at=? WHERE id=?",at,id);
                state(db.update("UPDATE schedule_task SET task_status='completed',complete_time=?,handler=?,handler_id=?,handle_result=? WHERE business_type='FOLLOW' AND business_id=? AND task_status='pending' AND is_deleted=0",at,a.name(),a.id(),note,id)==1);
                db.update("UPDATE care_case_task t JOIN schedule_task s ON s.id=t.follow_id SET t.completed=?,t.result=? WHERE s.business_type='FOLLOW' AND s.business_id=? AND t.completed IS NULL",at,note,id);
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
        if((next.equals("WAIT") || next.equals("REVIEW") || next.equals("FOLLOW") || next.equals("CLOSED"))
                && (!next.equals(node) || action.equals("TRANSFER") || action.equals("DECLINE")))location.clear(id);
        logAction(id,a,action,next,note);
        if(!next.equals("CLOSED") && Set.of("ACCEPT","DEPART","ARRIVE","ETA","TRANSFER","DECLINE","FALL","EMERGENCY","UNREACHABLE","HANDOVER","RESOLVE","APPROVE","RETURN").contains(action))
            notifyFamilyProgress(id,elder,action);
        request.finish("OK");
    }
    private void notifyFamilyProgress(long id,long elder,String action){
        var current=access.one("""
            SELECT a.alert_type,a.eta,a.arrived_at,a.responded_at,a.workflow_node,u.real_name AS owner_name
            FROM alert a LEFT JOIN user u ON u.id=a.owner_user_id WHERE a.id=?
            """,id);
        String owner=str(current,"owner_name");
        if(owner.isBlank()) owner="陪护人员";
        LocalDateTime eta=time(current,"eta");
        String arrival=time(current,"arrived_at")!=null?"已确认到场":
            eta==null?"预计到场时间待核实":
            !eta.isAfter(now())?"预计时间已过，尚未确认到场":
            "预计约"+Math.max(1,(Duration.between(now(),eta).getSeconds()+59)/60)+"分钟抵达（预计时间，非承诺）";
        String title=switch(action){
            case "ACCEPT" -> "陪护已确认接单";
            case "DEPART" -> "陪护已出发";
            case "ARRIVE" -> "陪护已到场";
            case "ETA" -> "预计抵达时间已更新";
            case "TRANSFER","DECLINE" -> "正在重新安排陪护";
            case "FALL" -> "现场已核实发生跌倒";
            case "EMERGENCY" -> "其他紧急事件已核实";
            case "UNREACHABLE" -> "暂未取得联系，正在请求协助";
            case "HANDOVER" -> "已登记现场交接结论";
            case "RESOLVE" -> "现场处置已提交复核";
            case "APPROVE" -> "复核完成，已安排回访";
            case "RETURN" -> "已退回重新核实";
            default -> "应急进度已更新";
        };
        String body=switch(action){
            case "ACCEPT","DEPART","ARRIVE","ETA" -> owner+"："+title+"，"+arrival+"。";
            case "TRANSFER","DECLINE" -> "正在重新安排响应人员，"+arrival+"。";
            default -> title+"。";
        };
        if(Set.of("WAIT","VERIFY","HANDLE").contains(str(current,"workflow_node"))){
            body += "FALL".equals(str(current,"alert_type"))
                ? "如在现场，请先确认老人意识和呼吸，不要贸然扶起或搬动；意识不清、呼吸异常或伤情严重时立即拨打120，遵循急救人员指导，不要等待陪护。"
                : "紧急情况请立即拨打120并遵循急救人员指导，不要等待陪护。";
        }
        notices.familyProgress(elder,"progress:"+id+":"+count(id),title,body,link(id));
    }
    private int count(long id){return db.queryForObject("SELECT COUNT(*) FROM alert_action_log WHERE alert_id=?",Integer.class,id);}

    public Map<String,Object> detail(long id){
        var a=access.actor();var row=access.one("SELECT * FROM alert WHERE id=? AND workflow_node IS NOT NULL AND is_deleted=0",id);
        long elder=number(row,"elder_id");access.require(a,elder);
        String node=str(row,"workflow_node");
        var owner=access.find("SELECT real_name,phone FROM user WHERE id=? AND status='active' AND deleted=0",row.get("owner_user_id"));
        row.put("ownerName",owner.get("real_name"));row.put("serverTime",now());row.put("demo",settings.isDemo());
        row.put("canDispatch",a.privileged() && !node.equals("CLOSED"));
        if(a.family()){
            boolean showPosition=row.get("archived_at")==null && DispatchLocation.enRouteScope(row) && location.canRead(a,elder);
            row.put("name",row.get("elder_name"));row.put("elderId",elder);row.put("label",PUBLIC.get(node));row.put("created",row.get("create_time"));
            row.put("id",String.valueOf(id));
            if(!node.equals("CLOSED"))row.put("ownerPhone",owner.get("phone"));
            row.keySet().retainAll(Set.of("id","name","elderId","label","created","ownerName","ownerPhone","eta","eta_updated_at","arrived_at","responded_at","departed_at","serverTime","alert_time","alert_type","demo"));
            if(showPosition)row.put("dispatchLocation",location.snapshot(id));
            row.put("progress",db.queryForList("SELECT public_text,create_time FROM alert_action_log WHERE alert_id=? AND public_text IS NOT NULL ORDER BY id",id));
            if(access.consent(elder,a.id(),"ADVICE") || access.consent(elder,a.id(),"MEDICAL") || access.consent(elder,a.id(),"CONFIRM"))
                addCase(row,id);
            return row;
        }
        allow(a.manager() || (a.worker() && number(row,"owner_user_id")==a.id()));
        row.put("id",String.valueOf(id));row.put("label",LABEL.get(node));
        row.put("canReview",a.manager()&&number(row,"resolved_by")!=a.id());
        row.put("canAct",true);
        if(row.get("archived_at")==null && (DispatchLocation.canNavigate(a,row) || a.privileged()))
            row.put("destination",location.destination(elder));
        if(row.get("archived_at")==null && DispatchLocation.enRouteScope(row)){
            if(a.worker())row.put("canShareLocation",true);
            if(a.worker() || location.canRead(a,elder))row.put("dispatchLocation",location.snapshot(id));
        }
        if(a.manager()){
            row.put("candidates",access.available(elder,now(),now().plusSeconds(1)));
            row.put("dispatches",db.queryForList("SELECT * FROM care_dispatch WHERE kind='ALERT' AND business_id=? ORDER BY version",id));
            row.put("receipts",db.queryForList("SELECT version,user_id,received,opened FROM care_receipt WHERE alert_id=?",id));
            row.put("escalations",db.queryForList("SELECT * FROM care_escalation WHERE alert_id=? ORDER BY created",id));
        }
        if(a.manager() || a.worker())addCase(row,id);
        if(Boolean.TRUE.equals(row.get("canAct")) && !node.equals("CLOSED")){
            row.put("contacts",db.queryForList("""
                SELECT DISTINCT family_name AS name,relationship,phone FROM elder_family
                WHERE elder_id=? AND is_deleted=0 AND is_emergency=1 AND TRIM(phone)<>''
                """,elder));
        }
        row.put("timeline",db.queryForList("SELECT actor_name,action,node,note,create_time FROM alert_action_log WHERE alert_id=? ORDER BY id",id));
        row.put("voiceReports",db.queryForList("SELECT transcript, created_at FROM resident_voice_request WHERE alert_id=? ORDER BY id DESC LIMIT 10",id));
        return row;
    }

    private void addCase(Map<String,Object> row,long id){
        var summary=access.find("SELECT id,state,plan_version FROM care_case WHERE alert_id=? AND deleted=0",id);
        if(!summary.isEmpty())row.put("case",summary);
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
            boolean backup=owner==0||row.get("escalated_at")!=null;
            boolean todo=active&&!a.family()&&(node.equals("REVIEW")?a.manager()&&number(row,"resolved_by")!=a.id():
                (a.worker()&&owner==a.id()) || (a.manager()&&(backup||row.get("follow_alerted")!=null||number(row,"handler_id")==a.id())));
            boolean follow=node.equals("FOLLOW");
            var due=follow?time(row,"follow_due"):node.equals("WAIT")?time(row,"response_due"):null;
            items.add(WorkItem.of("ALERT",row.get("id"),elder,str(row,"elder_name"),a.family()?"PROGRESS":node,
                a.family()?PUBLIC.get(node):LABEL.get(node)+(row.get("escalated_at")!=null?" · 已升级":""),
                follow&&!a.family()?time(row,"resolved_at"):time(row,"create_time"),a.family()?null:due,todo&&!follow,"",todo,
                number(row,"initiator_id")==a.id(),true,Boolean.TRUE.equals(row.get("acted"))||number(row,"acted")==1));
        }
    }
}
