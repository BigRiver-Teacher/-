package com.example.elderly.care;

import com.alibaba.fastjson2.JSON;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.time.*;
import java.util.*;
import static com.example.elderly.care.CareAccess.*;
import static com.example.elderly.care.RiskRules.*;

@Component
@RequiredArgsConstructor
class RiskEvidence {
    private final CareAccess access;
    private final JdbcTemplate db;
    private final RiskRules rules;
    private record Verified(String value,String id,String at){}
    private Map<String,Verified> supplements(long elder,LocalDateTime at){
        Map<String,Verified> result=new HashMap<>();
        var rows=db.queryForList("""
            SELECT id,verified_data,reviewed_at FROM risk_review WHERE elder_id=? AND kind='VERIFY' AND is_deleted=0
            AND reviewed_at BETWEEN ? AND ? ORDER BY id DESC
            """,elder,at.minusDays(Math.max(rules.getLongDays(),rules.getShortDays())),at);
        for(var row:rows){
            var data=JSON.parseObject(str(row,"verified_data"));
            for(String key:data.keySet())if(!time(row,"reviewed_at").isBefore(at.minusDays(rules.validity(key))))
                result.putIfAbsent(key,new Verified(data.getString(key),str(row,"id"),str(row,"reviewed_at")));
        }
        return result;
    }
    List<Factor> load(long elder){
        var at=now();var from=at.minusDays(rules.getShortDays());var since=at.minusDays(rules.getLongDays());
        var e=access.one("SELECT * FROM care_resident WHERE id=?",elder);
        var factors=new ArrayList<Factor>();
        var falls=db.queryForList("""
            SELECT id,severity,fall_time FROM fall_record WHERE elder_id=? AND is_deleted=0 AND fall_time BETWEEN ? AND ?
            ORDER BY fall_time DESC,id DESC
            """,elder,since,at);
        boolean severe=falls.stream().anyMatch(f->severe(str(f,"severity")));
        factors.add(rules.factor("fall",falls(falls.size(),severe),falls.isEmpty()?"未采集近期跌倒史，请核实是否无跌倒":
            "确认跌倒 "+falls.size()+" 次"+(severe?"，含重度跌倒":""),"跌倒记录",
            String.join(",",falls.stream().map(f->str(f,"id")).toList()),falls.isEmpty()?"":str(falls.get(0),"fall_time")));
        var gait=db.queryForList("""
            SELECT id,date,result FROM gait_record WHERE elder_id=? AND date BETWEEN ? AND ? AND COALESCE(UPPER(TRIM(source)),'') NOT IN ('SIMULATED','TEST','RANDOM')
            ORDER BY date DESC,id DESC
            """,elder,from,at).stream().filter(g->gait(str(g,"result"))>=0).findFirst().orElse(Map.of());
        int g=gait(str(gait,"result"));
        factors.add(rules.factor("gait",g,switch(g){case 0->"正常";case 10->"临界";case 20->"异常";case 25->"高风险";default->"缺少有效步态结论";},
            "步态记录",str(gait,"id"),str(gait,"date")));
        var records=db.queryForList("""
            SELECT id,record_time AS observed,importance AS level,'健康备注' AS origin FROM health_note
            WHERE elder_id=? AND is_deleted=0 AND record_time BETWEEN ? AND ? AND COALESCE(UPPER(TRIM(source)),'') NOT IN ('SIMULATED','TEST','RANDOM')
            UNION ALL SELECT o.visit_id,o.create_time,o.severity,'照护观察' FROM care_observation o JOIN care_visit v ON v.id=o.visit_id
            WHERE o.elder_id=? AND o.is_deleted=0 AND v.is_deleted=0 AND v.status='COMPLETED' AND o.create_time BETWEEN ? AND ?
            ORDER BY observed DESC,id DESC,origin
            """,elder,from,at,elder,from,at);
        var h=records.stream().max(Comparator.comparingInt(r->health(str(r,"level")))).orElse(Map.of());
        int severity=health(str(h,"level"));
        factors.add(rules.factor("health",severity,switch(severity){case 0->"正常";case 5->"一般异常";case 10->"重要异常";case 15->"紧急异常";default->"缺少有效健康备注或服务观察";},
            str(h,"origin"),str(h,"id"),str(h,"observed")));
        var inspection=access.find("""
            SELECT i.id,i.result,i.date FROM space s JOIN space_inspection i ON i.space_id=s.id
            WHERE s.elder_id=? AND s.occupancy_status IN ('occupied','已入住','入住') AND i.date BETWEEN ? AND ?
            AND (i.resident_id IS NULL OR i.resident_id=s.elder_id) AND (s.move_in_date IS NULL OR i.date>=DATE(s.move_in_date)) ORDER BY i.date DESC,i.create_time DESC,i.id DESC LIMIT 1
            """,elder,since.toLocalDate(),at.toLocalDate());
        int env=home(str(inspection,"result"));
        factors.add(rules.factor("home",env,switch(env){case 0->"合格";case 10->"需整改";case 15->"不合格";default->"缺少当前住所的有效检查";},
            "住所检查",str(inspection,"id"),str(inspection,"date")));
        int years=(int)number(e,"age");
        if(e.get("birth_date")!=null) years=Period.between(LocalDate.parse(str(e,"birth_date").substring(0,10)),at.toLocalDate()).getYears();
        factors.add(rules.factor("age",age(years),age(years)<0?"年龄缺失或不合理":years+" 岁","老人档案",String.valueOf(elder),""));
        int alone=alone(str(e,"residence_type"));
        var primary=access.primary(elder);
        String care=primary.isEmpty()?"缺少有效主责护工":"主责护工 "+str(primary,"name");
        factors.add(rules.factor("care",alone<0?-1:alone+(primary.isEmpty()?5:0),
            (alone<0?"请核实是否独居":alone==0?"非独居":"独居")+"，"+care,"档案与主责关系",str(primary,"caregiver_id"),""));
        var extra=supplements(elder,at);
        factors.replaceAll(f->{
            var x=extra.get(f.key());
            if(f.points()!=null || x==null)return f;
            int points=verified(f.key(),x.value());if(points<0)return f;
            if(f.key().equals("care")&&primary.isEmpty())points+=5;
            return rules.factor(f.key(),points,"已核验 · "+describe(x.value())+(f.key().equals("care")?"，"+care:""),"主管核验",x.id(),x.at());
        });
        return factors;
    }
    static String describe(String value){return switch(value){
        case "NONE"->"无跌倒";case "ONCE"->"一次跌倒";case "MULTIPLE"->"多次跌倒";case "SEVERE"->"重度跌倒";
        case "NORMAL"->"正常";case "BORDERLINE"->"临界";case "ABNORMAL"->"异常";case "HIGH_RISK"->"高风险";
        case "GENERAL"->"一般异常";case "IMPORTANT"->"重要异常";case "URGENT"->"紧急异常";
        case "PASS"->"合格";case "NEED_FIX"->"需整改";case "FAIL"->"不合格";case "ALONE"->"独居";case "SHARED"->"非独居";
        default -> value;
    };}
}
