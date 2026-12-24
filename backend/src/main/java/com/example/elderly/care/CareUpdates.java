package com.example.elderly.care;

import com.example.elderly.common.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static com.example.elderly.care.CareAccess.*;

@RestController
@RequestMapping("/api/care")
@RequiredArgsConstructor
public class CareUpdates {
    private final CareAccess access;

    @GetMapping("/updates")
    public Result<Map<String,Object>> snapshot(){
        var a=access.actor();var args=new ArrayList<Object>();
        String scope=access.residentSql(a,args);
        String own=a.worker()?" AND a.owner_user_id="+a.id():"";
        String notify=a.family()?"EXISTS(SELECT 1 FROM elder_family f WHERE f.elder_id=a.elder_id AND f.family_user_id="+a.id()+" AND f.is_deleted=0 AND f.is_push=1)":"1";
        var rows=a.expert()?List.of():access.db.queryForList("""
            SELECT CAST(a.id AS CHAR) id,a.elder_id elderId,e.name,a.dispatch_version version,
                a.workflow_node='WAIT' waiting,a.business_source='SAMPLE' sample,
                a.alert_type alertType,a.model_version modelVersion,
                (SELECT MAX(id) FROM alert_action_log WHERE alert_id=a.id) revision,
            """+notify+" AS notify FROM alert a JOIN elder e ON e.id=a.elder_id WHERE a.is_deleted=0 AND a.workflow_node<>'CLOSED'"+own+
            " AND a.elder_id IN ("+scope+") ORDER BY waiting DESC,a.create_time,a.id",args.toArray());
        var changes=a.expert()?List.of():access.db.queryForList("""
            SELECT v.elder_id elderId,COUNT(*) total,MAX(v.id) lastId,SUM(v.assignment_version) assignments,
              SUM(FIELD(v.status,'PLANNED','CHECKED_IN','SERVING','CHECKED_OUT','COMPLETED','CANCELLED','TERMINATED')) statuses,
              (SELECT MAX(c.id) FROM care_consent c WHERE c.elder_id=v.elder_id) consent
            """+(a.family()?"":",(SELECT MAX(p.id) FROM care_photo p JOIN care_visit x ON x.id=p.visit_id WHERE x.elder_id=v.elder_id AND p.is_deleted=0"+(a.worker()?" AND x.owner_user_id="+a.id():"")+") photos")+
            " FROM care_visit v WHERE v.is_deleted=0 AND v.elder_id IN ("+scope+")"+(a.family()?" AND v.status='COMPLETED'":own.replace("a.","v."))+" GROUP BY v.elder_id ORDER BY v.elder_id",args.toArray());
        var caseArgs=new ArrayList<Object>();
        var cases=access.db.queryForList("""
            SELECT c.id, (SELECT MAX(l.id) FROM care_case_log l WHERE l.case_id=c.id) revision,
                (SELECT MAX(co.id) FROM care_consent co WHERE co.elder_id=c.elder_id) consent
              FROM care_case c WHERE
            """+access.caseScope(a,caseArgs)+" ORDER BY c.id",caseArgs.toArray());
        return Result.success(Map.of("alerts",rows,"visits",changes,"cases",cases,"scope",access.ids(a),"serverTime",now()));
    }
    public record Receipt(long id,int version,String clientId,boolean opened){}
    @PostMapping("/updates/receipts")
    public Result<Void> receipt(@RequestBody Receipt r){
        var a=access.actor();var row=access.one("SELECT elder_id,owner_user_id,dispatch_version FROM alert WHERE id=? AND workflow_node IS NOT NULL AND is_deleted=0",r.id());
        access.require(a,number(row,"elder_id"));allow(a.manager()||a.family()||a.worker() && a.id()==number(row,"owner_user_id"));
        state(number(row,"dispatch_version")==r.version());
        access.db.update("""
           INSERT INTO care_receipt(alert_id,version,user_id,client_id,opened) VALUES(?,?,?,?,?)
           ON DUPLICATE KEY UPDATE opened=COALESCE(opened,VALUES(opened))
           """,r.id(),r.version(),a.id(),required(r.clientId(),64),r.opened()?now():null);
        return Result.success();
    }
}
