package com.example.elderly.care;

import com.example.elderly.common.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import java.time.*;
import static com.example.elderly.care.CareAccess.*;
import static com.example.elderly.care.VisitService.*;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class VisitController {
    private final VisitService visits;
    private final CareAccess access;
    private final JdbcTemplate db;
    private final CarePhotos photos;
    private final CareSettings settings;
    public record Note(String note){}
    public record Feedback(Integer rating,String feedback){}

    @PostMapping("/care/visits")
    public Result<Long> plan(@RequestBody Plan body){return Result.success(visits.plan(body));}
    @PostMapping("/care/visits/{id}/checkins")
    public Result<Void> clock(@PathVariable long id,@RequestBody VisitService.Clock body){visits.clock(id,body);return Result.success();}
    @PostMapping("/care/visits/{id}/items")
    public Result<Void> item(@PathVariable long id,@RequestBody Item body){visits.record(id,body);return Result.success();}
    @PostMapping("/care/visits/{id}/observation")
    public Result<Void> observe(@PathVariable long id,@RequestBody Observation body){visits.observe(id,body);return Result.success();}
    @PostMapping("/care/visits/{id}/submit")
    public Result<Void> submit(@PathVariable long id){visits.submit(id);return Result.success();}
    @PostMapping("/care/visits/{id}/cancel")
    public Result<Void> cancel(@PathVariable long id,@RequestBody Note body){visits.cancel(id,body.note());return Result.success();}
    @PostMapping("/care/visits/{id}/emergency")
    public Result<String> emergency(@PathVariable long id,@RequestBody(required=false) Note body){return Result.success(visits.emergency(id,body==null?null:body.note()));}
    @PostMapping("/care/exceptions/{id}/review")
    public Result<Void> review(@PathVariable long id,@RequestBody Note body){visits.review(id,body.note());return Result.success();}
    @GetMapping("/care/exceptions")
    public Result<List<Map<String,Object>>> exceptions(){
        var a=access.actor();a.manage();var ids=new HashSet<>(access.ids(a));
        var rows=db.queryForList("SELECT x.*,v.elder_id FROM care_exception x JOIN care_visit v ON v.id=x.visit_id WHERE v.is_deleted=0 AND x.is_deleted=0 ORDER BY x.id DESC");
        rows.removeIf(x->!ids.contains(number(x,"elder_id")));return Result.success(rows);
    }
    @PostMapping("/elder/portal/care/{id}/feedback")
    public Result<Void> feedback(@PathVariable long id,@RequestBody Feedback body){visits.feedback(id,body.rating(),body.feedback());return Result.success();}

    @GetMapping({"/care/visits","/elder/portal/care"})
    public Result<Map<String,Object>> list(@RequestParam(required=false) Long elderId,@RequestParam(required=false) String status,
        @RequestParam(required=false) LocalDate date,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="30") int size){
        check(page>0 && size>0 && size<=200,"分页无效");
        var a=access.actor();allow(!a.expert());
        if(elderId!=null)access.require(a,elderId);
        if(a.family())check(elderId!=null,"请选择老人");
        var params=new ArrayList<Object>();
        String from=" FROM care_visit v JOIN elder e ON e.id=v.elder_id WHERE v.is_deleted=0 AND v.elder_id IN ("+access.residentSql(a,params)+")";
        if(elderId!=null){from+=" AND v.elder_id=?";params.add(elderId);}
        if(a.worker()){from+=" AND v.owner_user_id=?";params.add(a.id());}
        if(a.family())from+=" AND v.status='COMPLETED'";
        if(status!=null && !status.isBlank()){from+=" AND v.status=?";params.add(status);}
        if(date!=null){
            String field=a.family()?"v.submitted_at":"v.starts";
            from+=" AND "+field+">=? AND "+field+"<?";
            params.add(date.atStartOfDay());params.add(date.plusDays(1).atStartOfDay());
        }
        var stats=access.one("SELECT COUNT(*) AS total,COALESCE(SUM(v.duration_seconds),0) AS seconds"+from,params.toArray());
        params.add(size);params.add((long)(page-1)*size);
        var rows=db.queryForList("""
            SELECT v.id,v.elder_id,e.name,(SELECT name FROM caregiver WHERE id=v.caregiver_id) AS caregiver,
                   v.status,v.starts,v.ends,v.checkin_at,v.checkout_at,v.submitted_at,v.duration_seconds
            """+(a.family()?"":",v.owner_user_id,(SELECT COUNT(*) FROM care_exception x WHERE x.visit_id=v.id AND x.is_deleted=0 AND x.reviewed_at IS NULL) AS pending")
            +from+" ORDER BY v.starts DESC,v.id DESC LIMIT ? OFFSET ?",params.toArray());
        return Result.success(Map.of("list",rows,"total",number(stats,"total"),"seconds",number(stats,"seconds"),"serverTime",now()));
    }

    @GetMapping({"/care/visits/{id}","/elder/portal/care/{id}"})
    public Result<Map<String,Object>> detail(@PathVariable long id,@RequestParam(required=false) Long elderId){
        var a=access.actor();var v=visits.read(a,id,false);long elder=number(v,"elder_id");
        if(elderId!=null)allow(elderId==elder);
        var e=access.resident(a,elder);var c=access.find("SELECT name,phone FROM caregiver WHERE id=?",v.get("caregiver_id"));
        var items=db.queryForList("SELECT item,status,note,recorded_at FROM care_visit_item WHERE visit_id=? AND is_deleted=0 ORDER BY id",id);
        for(var item:items){
            String key=str(item,"item");
            if(a.worker())item.put("canCapture",active(v)&&photos.permitted(elder,0,key));
            if(a.family() && !"DONE".equals(item.get("status")))item.remove("note");
            boolean allowed=photos.visible(a,elder,key);
            if(key.equals("CLEAN") && number(v,"proof_version")>=2){
                var tasks=db.queryForList("SELECT id,name,started_at,result,note,finished_at FROM care_housework WHERE visit_id=? ORDER BY ordinal",id);
                for(var t:tasks){
                    if(a.family())t.remove("note");
                    if(allowed)t.put("photos",db.queryForList("SELECT photo_id AS photoId,phase,captured_at,create_time FROM care_photo WHERE visit_id=? AND task_id=? AND replaced_by IS NULL AND is_deleted=0 ORDER BY id",id,t.get("id")));
                }
                item.put("tasks",tasks);
            }else if(allowed)item.put("photos",db.queryForList("SELECT id,create_time FROM care_photo WHERE visit_id=? AND item=? AND is_deleted=0 AND task_id IS NULL ORDER BY id",id,key));
        }
        var obs=access.find("SELECT mental,food,sleep_quality AS sleep,mobility,mood,medication,discomfort,severity,note,create_time FROM care_observation WHERE visit_id=? AND is_deleted=0",id);
        if(a.family()){
            v.keySet().retainAll(Set.of("id","elder_id","status","starts","ends","checkin_at","checkout_at","submitted_at","duration_seconds"));
            if(!obs.isEmpty())obs.keySet().retainAll(Set.of("mental","food","sleep","mobility","mood","create_time"));
            v.put("feedback",access.find("SELECT rating,feedback,confirmed_at,rated_at FROM care_feedback WHERE visit_id=? AND family_user_id=?",id,a.id()));
        }else{
            if(v.get("alert_id")!=null)v.put("alert_id",str(v,"alert_id"));
            v.put("canExecute",a.worker() && visits.validOwner(v));
            if(a.privileged())v.put("candidates",access.available(elder,time(v,"starts"),time(v,"ends")));
            v.put("amendments",db.queryForList("SELECT kind,note,created,actor_id FROM care_amendment WHERE visit_id=? ORDER BY id",id));
            v.put("exceptions",db.queryForList("SELECT * FROM care_exception WHERE visit_id=? AND is_deleted=0 ORDER BY id",id));
            v.put("checkins",db.queryForList("SELECT kind,reason,create_time FROM care_checkin WHERE visit_id=? ORDER BY id",id));
            v.put("feedbacks",db.queryForList("SELECT rating,feedback,confirmed_at FROM care_feedback WHERE visit_id=? AND is_deleted=0",id));
            v.put("risk",access.find("SELECT score,grade FROM risk_assessment WHERE elder_id=? AND is_deleted=0 ORDER BY id DESC LIMIT 1",elder));
        }
        v.put("demo",settings.isDemo());
        v.put("name",e.get("name"));v.put("caregiver",c.get("name"));v.put("caregiverPhone",c.get("phone"));
        v.put("items",items);v.put("observation",obs);v.put("serverTime",now());
        return Result.success(v);
    }
}
