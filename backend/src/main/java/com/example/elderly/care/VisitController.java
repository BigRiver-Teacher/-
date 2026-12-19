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
        Set<Long> ids=new HashSet<>(access.ids(a));
        var rows=db.queryForList("""
            SELECT v.id,v.elder_id,v.owner_user_id,e.name,c.name AS caregiver,v.status,v.starts,v.ends,v.checkin_at,v.checkout_at,v.submitted_at,v.duration_seconds,
                 (SELECT COUNT(*) FROM care_exception x WHERE x.visit_id=v.id AND x.reviewed_at IS NULL) AS pending
            FROM care_visit v JOIN elder e ON v.elder_id=e.id LEFT JOIN caregiver c ON v.caregiver_id=c.id
            WHERE v.is_deleted=0 ORDER BY v.starts DESC,v.id DESC
            """);
        rows.removeIf(r->!ids.contains(number(r,"elder_id")) || (elderId!=null && elderId!=number(r,"elder_id"))
            || (a.worker() && a.id()!=number(r,"owner_user_id")) || (a.family()&&!"COMPLETED".equals(r.get("status")))
            || (status!=null && !status.isBlank() && !status.equals(r.get("status")))
            || (date!=null && !date.equals(time(r,a.family()?"submitted_at":"starts").toLocalDate())));
        if(a.family()) rows.forEach(r->{r.remove("owner_user_id");r.remove("pending");});
        return Result.success(Map.of("list",rows.stream().skip((long)(page-1)*size).limit(size).toList(),"total",rows.size(),
            "seconds",rows.stream().mapToLong(r->number(r,"duration_seconds")).sum(),"serverTime",now()));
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
            if(!a.family() || photos.permitted(elder,a.id(),key))
                item.put("photos",db.queryForList("SELECT id,create_time FROM care_photo WHERE visit_id=? AND item=? AND is_deleted=0 ORDER BY id",id,key));
        }
        var obs=access.find("SELECT mental,food,sleep_quality AS sleep,mobility,mood,medication,discomfort,severity,note,create_time FROM care_observation WHERE visit_id=? AND is_deleted=0",id);
        if(a.family()){
            v.keySet().retainAll(Set.of("id","elder_id","status","starts","ends","checkin_at","checkout_at","submitted_at","duration_seconds"));
            if(!obs.isEmpty())obs.keySet().retainAll(Set.of("mental","food","sleep","mobility","mood","create_time"));
            v.put("feedback",access.find("SELECT rating,feedback,confirmed_at,rated_at FROM care_feedback WHERE visit_id=? AND family_user_id=?",id,a.id()));
        }else{
            if(v.get("alert_id")!=null)v.put("alert_id",str(v,"alert_id"));
            v.put("canExecute",a.worker() && a.id()==number(access.primary(elder),"user_id"));
            v.put("exceptions",db.queryForList("SELECT * FROM care_exception WHERE visit_id=? AND is_deleted=0 ORDER BY id",id));
            v.put("checkins",db.queryForList("SELECT kind,reason,create_time FROM care_checkin WHERE visit_id=? ORDER BY id",id));
            v.put("feedbacks",db.queryForList("SELECT rating,feedback,confirmed_at FROM care_feedback WHERE visit_id=? AND is_deleted=0",id));
            v.put("risk",access.find("SELECT score,grade FROM risk_assessment WHERE elder_id=? AND is_deleted=0 ORDER BY id DESC LIMIT 1",elder));
        }
        v.put("name",e.get("name"));v.put("caregiver",c.get("name"));v.put("caregiverPhone",c.get("phone"));
        v.put("items",items);v.put("observation",obs);v.put("serverTime",now());
        return Result.success(v);
    }
}
