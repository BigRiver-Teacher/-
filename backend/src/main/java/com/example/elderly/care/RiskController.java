package com.example.elderly.care;

import com.alibaba.fastjson2.JSON;
import com.example.elderly.common.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import static com.example.elderly.care.CareAccess.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/risk")
public class RiskController implements WorkItem.Source {
    private final RiskService risks;
    private final CareAccess access;
    private final JdbcTemplate db;
    private final RiskRules rules;
    private Actor staff(){var a=access.actor();allow(a.manager()||a.worker()||a.expert());return a;}
    private List<Map<String,Object>> rows(Actor actor){
        var args=new ArrayList<Object>();
        var rows=db.queryForList("""
            SELECT e.id,e.name,p.name AS primaryName,p.caregiver_id AS caregiverId,r.id AS assessmentId,
                   COALESCE(r.grade,'PENDING') AS grade,r.score,r.create_time AS assessed,r.basis,
                   r.score-(SELECT old.score FROM risk_assessment old WHERE old.elder_id=e.id AND old.id<r.id
                       AND old.is_deleted=0 AND old.score IS NOT NULL ORDER BY old.id DESC LIMIT 1) AS delta,
                   x.id AS reviewId,x.create_time AS requested
            FROM care_resident e LEFT JOIN care_primary p ON e.id=p.elder_id
            LEFT JOIN risk_assessment r ON r.id=(SELECT MAX(rr.id) FROM risk_assessment rr WHERE rr.elder_id=e.id AND rr.is_deleted=0)
            LEFT JOIN risk_review x ON x.open_elder=e.id
            """+" WHERE e.id IN ("+access.residentSql(actor,args)+") ORDER BY r.score DESC,e.id",args.toArray());
        for(var r:rows){
            long d=number(r,"delta");
            r.put("trend",r.get("delta")==null?"NEW":d>0?"UP":d<0?"DOWN":"FLAT");
        }
        return rows;
    }
    @GetMapping("/assessments")
    public Result<Map<String,Object>> list(@RequestParam(defaultValue="") String name,@RequestParam(defaultValue="") String grade,
        @RequestParam(defaultValue="") String trend,@RequestParam(defaultValue="") String caregiver,
        @RequestParam(defaultValue="false") boolean pendingReview,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size){
        var a=staff();check(page>0 && size>0 && size<=200,"分页无效");
        var ids=new HashSet<>(access.ids(a));var all=rows(a);
        var counts=all.stream().collect(Collectors.groupingBy(r->str(r,"grade"),Collectors.counting()));
        var since=now().minusDays(30);
        long rising=all.stream().filter(r->number(r,"delta")>0 && !time(r,"assessed").isBefore(since)).count();
        long reviews=all.stream().filter(r->r.get("reviewId")!=null).count();
        var history=new TreeMap<String,Long>();
        for(var entry:db.queryForList("""
            SELECT elder_id,DATE(create_time) AS day,score FROM risk_assessment WHERE is_deleted=0 AND create_time>=? AND score IS NOT NULL ORDER BY id
            """,since)){
            if(!ids.contains(number(entry,"elder_id")))continue;
            history.put(str(entry,"day")+"/"+entry.get("elder_id"),number(entry,"score"));
        }
        var series=history.entrySet().stream().collect(Collectors.groupingBy(e->e.getKey().substring(0,10),TreeMap::new,Collectors.averagingLong(Map.Entry::getValue)));
        all.removeIf(r->!str(r,"name").contains(name.trim()) || (!grade.isBlank()&&!grade.equals(r.get("grade"))) ||
                (!trend.isBlank()&&!trend.equals(r.get("trend"))) || !str(r,"primaryName").contains(caregiver.trim()) || (pendingReview&&r.get("reviewId")==null));
        var part=all.stream().skip((long)(page-1)*size).limit(size).toList();
        part.forEach(r->r.put("basis",r.get("basis")==null?List.of():JSON.parseArray(str(r,"basis"))));
        return Result.success(Map.of("list",part,"total",all.size(),"counts",counts,"reviews",reviews,"rising",rising,"series",series,"rules",rules));
    }
    @GetMapping("/assessments/{elder}")
    public Result<Map<String,Object>> detail(@PathVariable long elder){
        var a=staff();access.require(a,elder);
        var person=access.one("SELECT e.id,e.name,p.name AS primaryName FROM care_resident e LEFT JOIN care_primary p ON e.id=p.elder_id WHERE e.id=?",elder);
        var records=db.queryForList("SELECT id,score,grade,version,basis,create_time FROM risk_assessment WHERE elder_id=? AND is_deleted=0 ORDER BY id DESC",elder);
        for(var row:records)row.put("basis",JSON.parseArray(str(row,"basis")));
        var reviews=db.queryForList("""
            SELECT r.id,r.assessment_id,r.kind,r.opinion,r.measures,r.next_date,r.reviewed_at,r.create_time,u.real_name AS reviewer
            FROM risk_review r LEFT JOIN user u ON r.reviewer_id=u.id WHERE r.elder_id=? AND r.is_deleted=0 ORDER BY r.id DESC
            """,elder);
        if(a.worker())reviews.removeIf(r->"VERIFY".equals(r.get("kind")));
        return Result.success(Map.of("person",person,"records",records,"reviews",reviews,"rules",rules));
    }
    @PostMapping("/assessments/{elder}/refresh")
    public Result<Long> refresh(@PathVariable long elder){
        var a=staff();a.manage();access.require(a,elder);return Result.success(risks.refresh(elder));
    }
    @PostMapping("/reviews/{elder}/{kind}")
    public Result<Void> comment(@PathVariable long elder,@PathVariable String kind,@RequestBody RiskService.Note body){
        risks.comment(elder,kind,body);return Result.success();
    }
    @Override public void collect(Actor a,Set<Long> ids,List<WorkItem> items){
        if(a.family())return;
        for(var r:rows(a)){
            boolean pending="PENDING".equals(r.get("grade")), review=r.get("reviewId")!=null;
            boolean high=RiskRules.rank(str(r,"grade"))>=3;
            long elder=number(r,"id");
            if(!pending&&!review&&!high)continue;
            items.add(WorkItem.of("RISK",elder,elder,str(r,"name"),review?"REVIEW":pending?"VERIFY":"RISK",
                review?"风险待复核":pending?"补充评估资料":"重点风险提示",time(r,review?"requested":"assessed"),null,
                review&&"EXTREME".equals(r.get("grade")),"",a.manager()&&(pending||review),false,true,false));
        }
        for(var r:db.queryForList("""
            SELECT r.id,r.elder_id,r.kind,r.reviewed_at,e.name FROM risk_review r JOIN care_resident e ON e.id=r.elder_id
            WHERE r.is_deleted=0 AND r.reviewer_id=? AND r.reviewed_at IS NOT NULL
            """,a.id())){
            long elder=number(r,"elder_id");if(!ids.contains(elder))continue;
            items.add(WorkItem.of("RISK",r.get("id"),elder,str(r,"name"),str(r,"kind")+"_DONE",
                switch(str(r,"kind")){case "REVIEW"->"已复核风险";case "VERIFY"->"已核验资料";default->"已给出建议";},
                time(r,"reviewed_at"),null,false,"",false,"ADVICE".equals(r.get("kind")),false,true));
        }
    }
}
