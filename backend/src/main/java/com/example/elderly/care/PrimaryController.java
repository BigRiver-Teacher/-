package com.example.elderly.care;

import com.example.elderly.annotation.RequireRole;
import com.example.elderly.common.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static com.example.elderly.care.CareAccess.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
@RequireRole({"admin","staff","supervisor","caregiver","expert","elder"})
public class PrimaryController {
    private final CareAccess access;
    private final ApplicationEventPublisher events;
    private final CareSettings settings;

    @GetMapping("/care/config")
    public Result<Map<String,Object>> settings(){
        return Result.success(Map.of(
            "enabled",settings.isEnabled(), "demo",settings.isDemo(),
            "responseMinutes",settings.getResponseMinutes(), "lateMinutes",settings.getLateMinutes(),
            "followHours",settings.getFollowHours(), "photoRetentionDays",settings.getPhotoRetentionDays(),
            "medicalRetentionDays",settings.getMedicalRetentionDays()));
    }

    @GetMapping("/care/residents")
    public Result<List<Map<String,Object>>> residents(){
        var a=access.actor();
        Set<Long> ids=new HashSet<>(access.ids(a));
        var rows=access.db.queryForList("""
            SELECT e.id,e.name,e.community,e.address,p.name AS primaryName,p.caregiver_id AS caregiverId,
                p.phone AS caregiverPhone,p.user_id AS ownerId FROM care_resident e
            LEFT JOIN care_primary p ON p.elder_id=e.id ORDER BY e.id
            """);
        rows.removeIf(row->!ids.contains(number(row,"id")));
        if(a.family()||a.expert())rows.forEach(r->r.keySet().retainAll(Set.of("id","name","primaryName")));
        return Result.success(rows);
    }

    @GetMapping("/elder/{id}/primary-caregiver")
    public Result<Map<String,Object>> options(@PathVariable long id){
        var a=access.actor();a.manage();
        var elder=access.resident(a,id);
        var choices=access.db.queryForList("""
            SELECT c.id,c.name,c.community,MAX(r.is_primary) AS assigned,MAX(r.id) AS relationId
            FROM caregiver c JOIN user u ON u.id=c.user_id
            LEFT JOIN care_active_relation r ON r.caregiver_id=c.id AND r.elder_id=?
            WHERE c.status IN ('ACTIVE','在职') AND u.deleted=0 AND u.status='active' AND u.role='caregiver'
            AND c.community<>'' AND (NULLIF(u.community,'') IS NULL OR u.community=c.community)
            GROUP BY c.id,c.name,c.community ORDER BY assigned DESC, c.id
            """,id);
        if(!a.admin()) choices.removeIf(c->!Objects.equals(c.get("community"),a.community()));
        return Result.success(Map.of("elder",elder,"candidates",choices,"primary",access.primary(id)));
    }
    public record Choice(long caregiverId,boolean confirmBinding,boolean confirmCommunity) {}
    @PutMapping("/elder/{id}/primary-caregiver")
    @Transactional
    public Result<Void> assign(@PathVariable long id,@RequestBody Choice choice){
        var a=access.actor();a.manage();access.lock(id);
        var e=access.resident(a,id);
        var c=access.one("""
            SELECT c.* FROM caregiver c JOIN user u ON c.user_id=u.id
            WHERE c.id=? AND c.status IN ('ACTIVE','在职') AND u.role='caregiver' AND u.status='active' AND u.deleted=0
            AND c.community<>'' AND (NULLIF(u.community,'') IS NULL OR u.community=c.community) FOR UPDATE
            """,choice.caregiverId());
        if(!Objects.equals(e.get("community"),c.get("community"))){
            allow(a.admin());check(choice.confirmCommunity(),"需明确确认变更老人社区归属");
            access.db.update("UPDATE elder SET care_community=? WHERE id=?",c.get("community"),id);
        }
        var relation=access.find("SELECT id FROM care_active_relation WHERE elder_id=? AND caregiver_id=? ORDER BY id DESC LIMIT 1",id,choice.caregiverId());
        long rid=number(relation,"id");
        if(rid==0){
            check(choice.confirmBinding(),"请确认新建有效服务关系");
            rid=access.insert("INSERT INTO elder_caregiver(elder_id,elder_name,caregiver_id,caregiver_name,service_type,start_date,status,is_deleted) VALUES(?,?,?,?,'DAILY_CARE',NOW(),'ACTIVE',0)",id,e.get("name"),choice.caregiverId(),c.get("name"));
        }
        access.db.update("UPDATE elder_caregiver SET is_primary=0 WHERE elder_id=? AND is_primary=1",id);
        state(access.db.update("UPDATE elder_caregiver SET is_primary=1 WHERE id=? AND is_deleted=0",rid)==1);
        state(number(access.primary(id),"caregiver_id")==choice.caregiverId());
        access.audit(a,"指定主责","老人 #"+id+" 服务关系 #"+rid+" 护工 #"+choice.caregiverId());
        events.publishEvent(new CareChanged(id));
        return Result.success();
    }
}
