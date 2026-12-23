package com.example.elderly.care;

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

@Service
@Slf4j
@RequiredArgsConstructor
public class VisitService implements WorkItem.Source {
    static final Set<String> ITEMS=Set.of("MEAL","CLEAN","DAILY","MEDICATION","HEALTH","SAFETY");
    static final Set<String> RESULTS=Set.of("DONE","PARTIAL","MISSED","REFUSED");
    static final Set<String> OPEN=Set.of("CHECKED_IN","SERVING");
    static final Map<String,String> LABEL=Map.of("PLANNED","待签到","CHECKED_IN","已签到","SERVING","服务中","CHECKED_OUT","待提交日志","COMPLETED","已完成","CANCELLED","已取消","TERMINATED","已终止");
    final CareAccess access;
    private final JdbcTemplate db;
    private final CareSettings settings;
    private final CareNotices notices;
    private final AlarmFlow flow;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher events;
    public record Plan(long elderId,LocalDateTime starts,LocalDateTime ends,String address,List<String> items,String precautions,Long alertId,
                       Long caregiverId,List<String> tasks,String requestId){}
    public record Clock(String kind,String reason){}
    public record Item(String item,String status,String note){}
    public record Observation(String mental,String food,String sleep,String mobility,String mood,String medication,String discomfort,String severity,String note){}
    static String link(long id){return "/care/visits?id="+id;}
    static boolean active(Map<String,Object> v){return OPEN.contains(str(v,"status"));}

    @Transactional
    public long plan(Plan p){
        var a=access.actor();a.manage();access.lock(p.elderId());var elder=access.resident(a,p.elderId());
        var request=new CareRequests(access,a.id(),p.requestId(),"plan");
        String prior=request.begin(p);if(prior!=null)return Long.parseLong(prior);
        return create(p,a,elder,request,null);
    }
    long create(Plan p,Actor a,Map<String,Object> elder,CareRequests request,String batch){
        check(p.starts()!=null && p.ends()!=null && p.ends().isAfter(p.starts()) && Duration.between(p.starts(),p.ends()).toMinutes()>=1,"预约结束须晚于开始至少一分钟");
        check(p.items()!=null && !p.items().isEmpty() && ITEMS.containsAll(p.items()) && new HashSet<>(p.items()).size()==p.items().size(),"请选择有效且不重复的服务项目");
        long caregiver=p.caregiverId()==null?number(access.primary(p.elderId()),"caregiver_id"):p.caregiverId();
        check(caregiver>0,"请先指定有效主责或本次执行人");
        var primary=assignable(p.elderId(),caregiver,p.starts(),p.ends());
        long owner=number(primary,"user_id");
        if(p.items().contains("CLEAN")){
            check(p.tasks()!=null && !p.tasks().isEmpty() && p.tasks().size()<=30,"请填写1至30项具体家务");
            check(p.tasks().stream().map(t->required(t,80).toLowerCase(Locale.ROOT)).distinct().count()==p.tasks().size(),"家务名称不能重复");
        }
        var conflicts=db.queryForList("""
            SELECT id FROM care_visit WHERE (elder_id=? OR owner_user_id=?) AND is_deleted=0
            AND status NOT IN ('CANCELLED','TERMINATED') AND alert_id IS NULL AND starts<? AND ends>? FOR UPDATE
            """,p.elderId(),owner,p.ends(),p.starts());
        if(p.alertId()==null)check(conflicts.isEmpty(),"老人或主责护工已有重叠预约");
        else state(!access.find("SELECT id FROM alert WHERE id=? AND elder_id=? AND is_deleted=0 AND workflow_node<>'CLOSED' AND visit_id IS NULL FOR UPDATE",p.alertId(),p.elderId()).isEmpty());
        long id=access.insert("""
            INSERT INTO care_visit(elder_id,caregiver_id,owner_user_id,initiator_id,address,starts,ends,precautions,alert_id,status,late_due)
            VALUES(?,?,?,?,?,?,?,?,?,'PLANNED',?)
            """,p.elderId(),primary.get("caregiver_id"),owner,a.id(),required(p.address(),500),p.starts(),p.ends(),p.precautions(),p.alertId(),p.starts().plusMinutes(settings.getLateMinutes()));
        db.update("UPDATE care_visit SET proof_version=2,batch_id=?,assigned_until=? WHERE id=?",batch,p.caregiverId()==null?null:p.ends().plusHours(12),id);
        if(p.items().contains("CLEAN")){
            int ordinal=0;
            for(String name:p.tasks())db.update("INSERT INTO care_housework(visit_id,name,ordinal) VALUES(?,?,?)",id,name.trim(),++ordinal);
        }
        for(String item:p.items())db.update("INSERT INTO care_visit_item(visit_id,item) VALUES(?,?)",id,item);
        if(p.alertId()!=null){
            state(db.update("UPDATE alert SET visit_id=? WHERE id=? AND visit_id IS NULL",id,p.alertId())==1);
            db.update("INSERT INTO alert_action_log(alert_id,actor_id,actor_name,action,node,note) SELECT id,?,?,'LINK',workflow_node,? FROM alert WHERE id=?",a.id(),a.name(),"应急上门 #"+id,p.alertId());
            if(!conflicts.isEmpty())exception(id,p.elderId(),"CONFLICT","应急服务影响普通预约 "+conflicts);
        }
        notices.send(owner,"plan:"+id,"新的上门服务预约",link(id));
        access.audit(a,"创建预约","服务 #"+id+" 老人 #"+elder.get("id"));
        request.finish(id);return id;
    }
    Map<String,Object> assignable(long elder,long caregiver,LocalDateTime start,LocalDateTime end){
        access.one("SELECT id FROM caregiver WHERE id=? FOR UPDATE",caregiver);
        var match=access.available(elder,start,end).stream().filter(r->number(r,"caregiver_id")==caregiver).findFirst();
        check(match.isPresent(),"执行人不在本社区有效关系内、休假或班次冲突");
        return match.orElseThrow();
    }
    boolean validOwner(Map<String,Object> v){
        long elder=number(v,"elder_id"),owner=number(v,"owner_user_id");
        if(v.get("assigned_until")==null && number(access.primary(elder),"user_id")!=owner)return false;
        if(v.get("assigned_until")!=null && !time(v,"assigned_until").isAfter(now()))return false;
        return access.available(elder,time(v,"starts"),time(v,"ends")).stream().anyMatch(r->number(r,"user_id")==owner);
    }
    Map<String,Object> read(Actor a,long id,boolean lock){
        var v=access.one("SELECT * FROM care_visit WHERE id=? AND is_deleted=0"+(lock?" FOR UPDATE":""),id);
        long elder=number(v,"elder_id");access.require(a,elder);
        allow(a.manager() || (a.worker() && a.id()==number(v,"owner_user_id")) || (a.family()&&"COMPLETED".equals(v.get("status"))));
        return v;
    }
    Map<String,Object> execute(Actor a,long id){
        var v=read(a,id,true);
        allow(a.worker() && validOwner(v));
        return v;
    }
    void exception(long id,long elder,String kind,String note){
        db.update("INSERT INTO care_exception(visit_id,kind,reason) VALUES(?,?,?) ON DUPLICATE KEY UPDATE reason=COALESCE(VALUES(reason),reason)",id,kind,note);
        notices.managers(elder,"exception:"+id+":"+kind,"上门服务异常待核实",link(id),false);
    }
    @Scheduled(fixedDelayString="${care.scan-ms:15000}")
    public void scan(){
        if(!settings.isEnabled())return;
        var due=db.queryForList("""
            SELECT v.id FROM care_visit v LEFT JOIN care_primary p ON p.elder_id=v.elder_id
            WHERE v.status IN ('PLANNED','CHECKED_IN','SERVING','CHECKED_OUT') AND v.is_deleted=0 AND
            ((v.status='PLANNED' AND v.late_due<=NOW() AND NOT EXISTS(SELECT 1 FROM care_exception x WHERE x.visit_id=v.id AND x.kind='LATE'))
             OR (((v.assigned_until IS NULL AND (p.user_id IS NULL OR p.user_id<>v.owner_user_id)) OR v.assigned_until<=NOW()) AND NOT EXISTS(SELECT 1 FROM care_exception x WHERE x.visit_id=v.id AND x.kind='OWNER')))
            """,Long.class);
        for(long id:due){
            try {tx.executeWithoutResult(s->{
                var v=access.one("SELECT * FROM care_visit WHERE id=? AND is_deleted=0 FOR UPDATE",id);
                long elder=number(v,"elder_id");String status=str(v,"status");
                if(Set.of("CANCELLED","TERMINATED","COMPLETED").contains(status))return;
                if(!validOwner(v))exception(id,elder,"OWNER","主责关系已变化，请主管处理原服务单");
                if(status.equals("PLANNED") && !time(v,"late_due").isAfter(now())){
                    exception(id,elder,"LATE",null);notices.send(number(v,"owner_user_id"),"late:"+id,"预约已超时未签到",link(id));
                }
            });}catch(Exception ex){log.error("服务异常扫描失败 #{}",id,ex);}
        }
    }
    @Transactional
    public void clock(long id,Clock clock){
        var a=access.actor();var v=execute(a,id);long elder=number(v,"elder_id");var at=now();
        String reason=clock.reason();
        if("IN".equals(clock.kind())){
            state("PLANNED".equals(v.get("status")));
            if(!at.isBefore(time(v,"late_due")))exception(id,elder,"LATE",required(reason,500));
            state(db.update("UPDATE care_visit SET checkin_at=?,status='CHECKED_IN' WHERE id=? AND status='PLANNED'",at,id)==1);
        }else{
            check("OUT".equals(clock.kind()),"打卡类型应为 IN 或 OUT");state(active(v));
            if(number(v,"proof_version")>=2)validateProof(id);
            long seconds=Duration.between(time(v,"checkin_at"),at).getSeconds();
            long plan=Duration.between(time(v,"starts"),time(v,"ends")).getSeconds();
            if(seconds*5<plan*4)exception(id,elder,"SHORT",required(reason,500));
            db.update("UPDATE care_visit SET checkout_at=?,duration_seconds=?,status='CHECKED_OUT' WHERE id=?",at,seconds,id);
        }
        db.update("INSERT INTO care_checkin(visit_id,kind,actor_id,reason,create_time) VALUES(?,?,?,?,?)",id,clock.kind(),a.id(),reason,at);
    }
    @Transactional
    public void record(long id,Item item){
        var a=access.actor();var v=execute(a,id);state(active(v)||"CHECKED_OUT".equals(v.get("status")));
        check(!"CLEAN".equals(item.item()) || number(v,"proof_version")<2,"请逐项填写家务结果");
        check(item.status()!=null&&RESULTS.contains(item.status()),"请选择项目完成情况");
        check(item.note()==null || item.note().length()<=1000,"项目说明最多1000字");
        if(!item.status().equals("DONE"))required(item.note(),1000);
        var old=access.one("SELECT status,note FROM care_visit_item WHERE visit_id=? AND item=? AND is_deleted=0",id,item.item());
        if(item.status().equals(old.get("status")) && Objects.equals(item.note(),old.get("note")))return;
        state(db.update("UPDATE care_visit_item SET status=?,note=?,recorded_at=NOW() WHERE visit_id=? AND item=? AND is_deleted=0",item.status(),item.note(),id,item.item())==1);
        db.update("UPDATE care_visit SET status='SERVING' WHERE id=? AND status='CHECKED_IN'",id);
    }
    static void validate(Observation o){
        check(Arrays.asList("良好","一般","较差","未观察").contains(o.mental()) && Arrays.asList("正常","较少","未进食","未观察").contains(o.food())
            && Arrays.asList("正常","一般","较差","未知").contains(o.sleep()) && Arrays.asList("独立活动","需要搀扶","卧床","未观察").contains(o.mobility())
            && Arrays.asList("平稳","低落","焦虑","未观察").contains(o.mood()) && Arrays.asList("已提醒","未提醒","无需提醒","未知").contains(o.medication())
            && Arrays.asList("无","有","未观察").contains(o.discomfort()) && Arrays.asList("NORMAL","GENERAL","IMPORTANT","URGENT").contains(o.severity()),"请完整填写生活观察");
        check(o.note()==null || o.note().length()<=1000,"观察说明最多1000字");
        if(!"NORMAL".equals(o.severity()))required(o.note(),1000);
    }
    @Transactional
    public void observe(long id,Observation o){
        var a=access.actor();var v=execute(a,id);state(active(v)||"CHECKED_OUT".equals(v.get("status")));validate(o);
        db.update("""
            INSERT INTO care_observation(visit_id,elder_id,actor_id,mental,food,sleep_quality,mobility,mood,medication,discomfort,severity,note)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE mental=VALUES(mental),food=VALUES(food),sleep_quality=VALUES(sleep_quality),
            mobility=VALUES(mobility),mood=VALUES(mood),medication=VALUES(medication),discomfort=VALUES(discomfort),severity=VALUES(severity),note=VALUES(note),create_time=NOW()
            """,id,v.get("elder_id"),a.id(),o.mental(),o.food(),o.sleep(),o.mobility(),o.mood(),o.medication(),o.discomfort(),o.severity(),o.note());
        if(Set.of("IMPORTANT","URGENT").contains(o.severity()))exception(id,number(v,"elder_id"),"HEALTH",o.note());
    }
    void validateProof(long id){
        check(access.find("SELECT id FROM care_visit_item WHERE visit_id=? AND is_deleted=0 AND status IS NULL",id).isEmpty(),"请先记录全部服务项目");
        check(!access.find("SELECT id FROM care_observation WHERE visit_id=? AND is_deleted=0",id).isEmpty(),"请先保存生活观察");
        for(var task:db.queryForList("SELECT * FROM care_housework WHERE visit_id=?",id)){
            check(task.get("result")!=null,"尚未记录："+task.get("name"));
            if("DONE".equals(task.get("result")))check(task.get("started_at")!=null && paired(number(task,"id")),"缺少前后照："+task.get("name"));
        }
    }
    boolean paired(long task){
        return db.queryForObject("SELECT COUNT(DISTINCT phase) FROM care_photo WHERE task_id=? AND replaced_by IS NULL AND is_deleted=0 AND phase IN ('BEFORE','AFTER')",Integer.class,task)==2;
    }
    @Transactional
    public void submit(long id){
        var a=access.actor();var v=execute(a,id);state("CHECKED_OUT".equals(v.get("status")));
        if(number(v,"proof_version")>=2)validateProof(id);
        long elder=number(v,"elder_id");
        var items=db.queryForList("SELECT * FROM care_visit_item WHERE visit_id=? AND is_deleted=0",id);
        check(!items.isEmpty() && items.stream().allMatch(i->i.get("status")!=null),"尚有服务项目未记录");
        check(!access.find("SELECT id FROM care_observation WHERE visit_id=? AND is_deleted=0",id).isEmpty(),"请先保存生活观察");
        for(var item:items)if(!item.get("status").equals("DONE") && !("CLEAN".equals(item.get("item")) && number(v,"proof_version")>=2))exception(id,elder,"ITEM_"+item.get("item"),str(item,"note"));
        state(db.update("UPDATE care_visit SET status='COMPLETED',submitted_at=NOW() WHERE id=? AND status='CHECKED_OUT'",id)==1);
        db.update("UPDATE care_case_task SET completed=NOW(),result='上门服务已提交' WHERE visit_id=? AND completed IS NULL",id);
        notices.family(elder,"summary:"+id,"照护小结已更新 · 本次服务 "+number(v,"duration_seconds")/60+" 分钟",link(id)+"&elderId="+elder);
        access.audit(a,"提交照护日志","服务 #"+id);events.publishEvent(new CareChanged(elder));
    }
    @Transactional
    public void cancel(long id,String reason){
        var a=access.actor();a.manage();var v=read(a,id,true);required(reason,500);
        boolean planned="PLANNED".equals(v.get("status"));state(planned || active(v) || "CHECKED_OUT".equals(v.get("status")));
        if(!planned)exception(id,number(v,"elder_id"),"TERMINATED",reason);
        db.update("UPDATE care_visit SET status=?,cancelled_reason=? WHERE id=?",planned?"CANCELLED":"TERMINATED",reason,id);
        access.audit(a,"取消或终止服务","服务 #"+id+" "+reason);notices.send(number(v,"owner_user_id"),"cancel:"+id,"上门服务已取消或终止",link(id));
    }
    @Transactional
    public String emergency(long id,String note){
        var a=access.actor();var v=read(a,id,true);allow(a.worker()||a.manager());
        long elder=number(v,"elder_id");var e=access.resident(a,elder);
        state(!Set.of("CANCELLED","TERMINATED","COMPLETED").contains(str(v,"status")));
        var prior=access.find("SELECT id FROM alert WHERE visit_id=? AND workflow_node<>'CLOSED' AND is_deleted=0 FOR UPDATE",id);
        if(!prior.isEmpty())return str(prior,"id");
        long alarm=access.insert("""
            INSERT INTO alert(elder_id,elder_name,alert_type,level,description,alert_time,location,status,contact_phone)
            VALUES(?,?,'EMERGENCY','high',?,NOW(),?,'pending',?)
            """,elder,e.get("name"),note==null||note.isBlank()?"上门服务紧急上报":required(note,1000),v.get("address"),e.get("phone"));
        flow.start(alarm,elder,"VISIT",id);
        db.update("UPDATE care_visit SET alert_id=COALESCE(alert_id,?) WHERE id=?",alarm,id);
        return String.valueOf(alarm);
    }
    @Transactional
    public void review(long id,String note){
        var a=access.actor();a.manage();var ex=access.one("SELECT * FROM care_exception WHERE id=? AND is_deleted=0",id);
        read(a,number(ex,"visit_id"),true);
        state(db.update("UPDATE care_exception SET reviewer_id=?,reviewed_at=NOW(),conclusion=? WHERE id=? AND reviewed_at IS NULL",a.id(),required(note,1000),id)==1);
        access.audit(a,"复核服务异常","异常 #"+id);
    }
    @Transactional
    public void feedback(long id,Integer rating,String feedback){
        var a=access.actor();allow(a.family());read(a,id,true);
        check(feedback==null || feedback.length()<=1000,"评价最多1000字");
        check(rating==null || (rating>=1&&rating<=5),"请选择1至5星");
        var old=access.find("SELECT * FROM care_feedback WHERE visit_id=? AND family_user_id=? FOR UPDATE",id,a.id());
        if(old.isEmpty())db.update("INSERT INTO care_feedback(visit_id,family_user_id,confirmed_at,rating,feedback,rated_at) VALUES(?,?,NOW(),?,?,?)",id,a.id(),rating,feedback,rating==null?null:now());
        else {
            state(rating!=null && old.get("rating")==null);
            state(db.update("UPDATE care_feedback SET rating=?,feedback=?,rated_at=NOW() WHERE visit_id=? AND family_user_id=? AND rated_at IS NULL",rating,feedback,id,a.id())==1);
        }
    }
    @Override public void collect(Actor a,Set<Long> ids,List<WorkItem> items){
        if(a.expert())return;
        var args=new ArrayList<Object>();args.add(a.id());args.add(a.id());
        for(var r:db.queryForList("""
            SELECT v.id,v.elder_id,v.status,v.owner_user_id,v.initiator_id,v.starts,v.create_time,v.late_due,e.name,IF(v.assigned_until IS NULL,p.user_id,IF(v.assigned_until>NOW(),v.owner_user_id,NULL)) AS current_owner,
            EXISTS(SELECT 1 FROM care_exception x WHERE x.visit_id=v.id AND x.reviewed_at IS NULL) AS open_issue,
            EXISTS(SELECT 1 FROM care_exception x WHERE x.visit_id=v.id AND x.reviewer_id=?) AS reviewed,
            EXISTS(SELECT 1 FROM care_feedback f WHERE f.visit_id=v.id AND f.family_user_id=?) AS feedback
            FROM care_visit v JOIN elder e ON v.elder_id=e.id LEFT JOIN care_primary p ON p.elder_id=v.elder_id WHERE v.is_deleted=0
            """+" AND v.elder_id IN ("+access.residentSql(a,args)+")",args.toArray())){
            long elder=number(r,"elder_id");if(!ids.contains(elder))continue;
            String status=str(r,"status");boolean completed=status.equals("COMPLETED");
            boolean owner=number(r,"owner_user_id")==a.id(),open=OPEN.contains(status)||Set.of("PLANNED","CHECKED_OUT").contains(status);
            if((a.worker()&&!owner)||(a.family()&&!completed))continue;
            boolean issue=a.manager() && number(r,"open_issue")!=0, responded=number(r,"feedback")!=0;
            boolean todo=a.family()?!responded:issue || (open && owner && number(r,"current_owner")==a.id());
            boolean planned=status.equals("PLANNED");
            items.add(WorkItem.of("VISIT",r.get("id"),elder,str(r,"name"),issue?"EXCEPTION":status,
                issue?"服务异常待复核":a.family()&&!responded?"确认服务与评价":LABEL.get(status),planned?time(r,"starts"):time(r,"create_time"),
                planned&&!issue?time(r,"late_due"):null,false,"",todo,number(r,"initiator_id")==a.id(),true,
                (owner&&completed)||responded||number(r,"reviewed")!=0));
        }
    }
}
