package com.example.elderly.care;

import com.example.elderly.common.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static com.example.elderly.care.CareAccess.*;
import static com.example.elderly.care.VisitService.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/care/visits")
public class Housework {
    private final VisitService visits;
    private final CareAccess access;
    private final CareNotices notices;
    public record Change(long caregiverId,int expectedVersion,String reason,boolean remaining,String requestId){}
    public record Task(String result,String note,String requestId){}
    public record Batch(List<Plan> plans,String requestId){}

    @PostMapping("/preview")
    public Result<?> preview(@RequestBody Batch b){
        var a=access.actor();a.manage();var out=new ArrayList<Map<String,Object>>();
        check(b.plans()!=null && !b.plans().isEmpty() && b.plans().size()<=62,"每批限1至62次");
        for(var p:b.plans()){
            access.require(a,p.elderId());check(p.starts()!=null && p.ends()!=null && p.starts().isBefore(p.ends()),"请核对服务时间");
            var options=access.available(p.elderId(),p.starts(),p.ends());
            var who=options.stream().filter(r->p.caregiverId()==null?number(r,"is_primary")==1:p.caregiverId()==number(r,"caregiver_id")).findFirst();
            var clashes=access.db.queryForList("""
                SELECT starts,ends FROM care_visit WHERE (elder_id=? OR owner_user_id=?) AND is_deleted=0
                 AND status NOT IN ('CANCELLED','TERMINATED') AND alert_id IS NULL AND starts<? AND ends>?
                """,p.elderId(),number(who.orElse(Map.of()),"user_id"),p.ends().plusMinutes(15),p.starts().minusMinutes(15));
            boolean overlap=clashes.stream().anyMatch(r->time(r,"starts").isBefore(p.ends()) && time(r,"ends").isAfter(p.starts()));
            out.add(Map.of("starts",p.starts(),"options",options,"blocked",who.isEmpty() || overlap && p.alertId()==null,
                "message",who.isEmpty()?"缺少可用执行人":overlap?"已有重叠预约":!clashes.isEmpty()?"路程不足15分钟":"可安排"));
        }
        return Result.success(out);
    }
    @PostMapping("/batch") @Transactional
    public Result<?> batch(@RequestBody Batch b){
        var a=access.actor();a.manage();check(b.plans()!=null && !b.plans().isEmpty() && b.plans().size()<=62,"每批限1至62次");
        var request=new CareRequests(access,a.id(),required(b.requestId(),64),"batch");
        var old=request.begin(b);if(old!=null)return Result.success(Arrays.stream(old.split(",")).map(Long::parseLong).toList());
        var ids=new ArrayList<Long>();String batch=UUID.randomUUID().toString();
        for(var p:b.plans()){
            access.lock(p.elderId());var elder=access.resident(a,p.elderId());
            ids.add(visits.create(p,a,elder,new CareRequests(access,a.id(),null,"batch-item"),batch));
        }
        request.finish(String.join(",",ids.stream().map(Object::toString).toList()));return Result.success(ids);
    }
    @PostMapping("/{id}/reassign") @Transactional
    public Result<Void> reassign(@PathVariable long id,@RequestBody Change cmd){
        var a=access.actor();allow(a.privileged());var v=visits.read(a,id,true);
        var request=new CareRequests(access,a.id(),required(cmd.requestId(),64),"reassign:"+id);
        if(request.begin(cmd)!=null)return Result.success();
        state(cmd.expectedVersion()==number(v,"assignment_version") && "PLANNED".equals(v.get("status")));
        var rows=cmd.remaining() && v.get("batch_id")!=null?access.db.queryForList("SELECT * FROM care_visit WHERE batch_id=? AND elder_id=? AND starts>=? AND status='PLANNED' AND is_deleted=0 ORDER BY id FOR UPDATE",v.get("batch_id"),v.get("elder_id"),v.get("starts")):List.of(v);
        for(var row:rows){
            long visit=number(row,"id"),previous=number(row,"owner_user_id"),version=number(row,"assignment_version")+1;
            var next=visits.assignable(number(row,"elder_id"),cmd.caregiverId(),time(row,"starts"),time(row,"ends"));
            long owner=number(next,"user_id");check(owner!=previous,"请选择另一位护工");
            check(access.find("SELECT id FROM care_visit WHERE owner_user_id=? AND id<>? AND is_deleted=0 AND status NOT IN ('TERMINATED','CANCELLED') AND starts<? AND ends>? FOR UPDATE",owner,visit,row.get("ends"),row.get("starts")).isEmpty(),"执行人有重叠预约");
            access.dispatch("VISIT",visit,version,previous,owner,a,cmd.reason());
            access.db.update("UPDATE care_visit SET caregiver_id=?,owner_user_id=?,assignment_version=?,assigned_until=DATE_ADD(ends,INTERVAL 12 HOUR) WHERE id=?",cmd.caregiverId(),owner,version,visit);
            notices.send(owner,"plan:"+visit+":"+version,"您有新的代班预约",link(visit));
        }
        request.finish("OK");return Result.success();
    }
    @PostMapping("/{id}/tasks/{task}") @Transactional
    public Result<Void> task(@PathVariable long id,@PathVariable long task,@RequestBody Task cmd){
        var a=access.actor();var v=visits.execute(a,id);
        var request=new CareRequests(access,a.id(),required(cmd.requestId(),64),"task:"+id+":"+task);
        if(request.begin(cmd)!=null)return Result.success();
        var t=access.one("SELECT * FROM care_housework WHERE id=? AND visit_id=?",task,id);
        state(active(v) && t.get("result")==null);
        String result=required(cmd.result(),24);
        if(result.equals("START")){
            state(t.get("started_at")==null);
            check(!access.find("SELECT id FROM care_photo WHERE task_id=? AND phase='BEFORE' AND replaced_by IS NULL AND is_deleted=0",task).isEmpty(),"请先上传劳动前照片，无法拍摄请登记异常");
            access.db.update("UPDATE care_housework SET started_at=NOW() WHERE id=?",task);
        }else{
            check(RESULTS.contains(result) || result.equals("NO_PROOF"),"请选择具体家务结果");
            if(result.equals("DONE"))check(t.get("started_at")!=null && visits.paired(task),"请依次完成前照、开始劳动和后照");
            else visits.exception(id,number(v,"elder_id"),"PROOF_"+task,required(cmd.note(),1000));
            check(cmd.note()==null || cmd.note().length()<=1000,"说明过长");
            access.db.update("UPDATE care_housework SET result=?,note=?,finished_at=NOW() WHERE id=?",result,cmd.note(),task);
            var summary=access.one("SELECT COUNT(*) total,COUNT(result) done,SUM(result='DONE') normal FROM care_housework WHERE visit_id=?",id);
            if(number(summary,"total")==number(summary,"done")){
                boolean ok=number(summary,"normal")==number(summary,"total");
                access.db.update("UPDATE care_visit_item SET status=?,note=?,recorded_at=NOW() WHERE visit_id=? AND item='CLEAN'",ok?"DONE":"PARTIAL",ok?"逐项完成":"部分项目需复核",id);
            }
        }
        access.db.update("UPDATE care_visit SET status='SERVING' WHERE id=?",id);
        request.finish("OK");return Result.success();
    }
    @PostMapping("/{id}/amendments") @Transactional
    public Result<Void> amend(@PathVariable long id,@RequestBody VisitController.Note n){
        var a=access.actor();var v=visits.read(a,id,true);state("COMPLETED".equals(v.get("status")));
        String note=required(n.note(),1000);
        access.db.update("INSERT INTO care_amendment(visit_id,actor_id,kind,note) VALUES(?,?,?,?)",id,a.id(),a.family()?"DISPUTE":"CORRECTION",note);
        if(a.family())visits.exception(id,number(v,"elder_id"),"DISPUTE_"+a.id(),note);
        return Result.success();
    }
}
