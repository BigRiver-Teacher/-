package com.example.elderly.care;

import com.example.elderly.common.Result;
import com.example.elderly.service.PrivateFiles;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.util.*;
import static com.example.elderly.care.CareAccess.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/care")
public class CarePhotos {
    private final VisitService visits;
    private final CareAccess access;
    private final PrivateFiles files;
    public record Consent(long elderId,Long familyUserId,String item,boolean granted,String evidence){}

    boolean permitted(long elder,long family,String item){
        return access.consent(elder,family,item);
    }
    private boolean familyScope(String item){return Set.of("MEDICAL","CONFIRM","ADVICE").contains(item);}
    boolean visible(Actor a,long elder,String item){
        return a.privileged() || a.worker() || (a.family() && permitted(elder,0,item) && permitted(elder,a.id(),item));
    }
    @GetMapping("/consents")
    public Result<Map<String,Object>> consents(@RequestParam long elderId){
        var a=access.actor();allow(a.privileged());access.require(a,elderId);
        var family=access.db.queryForList("""
            SELECT DISTINCT u.id,u.real_name AS name FROM elder_family f JOIN user u ON f.family_user_id=u.id
            WHERE f.elder_id=? AND f.is_deleted=0 AND u.deleted=0 AND u.role='elder' AND u.status='active'
            """,elderId);
        var history=access.db.queryForList("""
            SELECT c.id,c.family_user_id AS familyUserId,c.item,c.granted+0 AS granted,c.evidence,c.create_time AS created,u.real_name AS actor
            FROM care_consent c JOIN user u ON u.id=c.actor_id WHERE c.elder_id=? AND c.is_deleted=0 ORDER BY c.id DESC
            """,elderId);
        return Result.success(Map.of("family",family,"history",history));
    }
    @PostMapping("/consents") @Transactional
    public Result<Void> change(@RequestBody Consent c){
        var a=access.actor();allow(a.privileged());access.lock(c.elderId());access.require(a,c.elderId());
        check(c.item()!=null && (VisitService.ITEMS.contains(c.item())
            || (familyScope(c.item()) || DispatchLocation.FAMILY_CONSENT.equals(c.item())) && c.familyUserId()!=null && c.familyUserId()>0),"服务项目无效");
        long family=c.familyUserId()==null?0:c.familyUserId();
        if(family!=0 && c.granted())allow(!access.find("""
            SELECT f.id FROM elder_family f JOIN user u ON f.family_user_id=u.id WHERE f.elder_id=? AND f.family_user_id=?
            AND f.is_deleted=0 AND u.deleted=0 AND u.status='active' AND u.role='elder'
            """,c.elderId(),family).isEmpty());
        state(permitted(c.elderId(),family,c.item())!=c.granted());
        access.db.update("INSERT INTO care_consent(elder_id,family_user_id,item,granted,actor_id,evidence) VALUES(?,?,?,?,?,?)",
            c.elderId(),family,c.item(),c.granted(),a.id(),required(c.evidence(),500));
        access.audit(a,c.granted()?"登记同意":"撤回同意","老人 #"+c.elderId()+" 账号 #"+family+" 项目 "+c.item());
        return Result.success();
    }
    static String folder(long visit,String item){return "care/"+visit+"/"+item;}
    public record Ticket(long visitId,long taskId,String phase,String requestId){}
    private Map<String,Object> verify(Actor a,Map<String,Object> v,long task,String phase){
        state(VisitService.active(v));allow(permitted(number(v,"elder_id"),0,"CLEAN"));
        var t=access.one("SELECT * FROM care_housework WHERE visit_id=? AND id=?",v.get("id"),task);
        state(t.get("result")==null && (t.get("started_at")==null?"BEFORE":"AFTER").equals(phase));return t;
    }
    @PostMapping("/photos/prepare") @Transactional
    public Result<Void> prepare(@RequestBody Ticket body){
        var a=access.actor();verify(a,visits.execute(a,body.visitId()),body.taskId(),body.phase());return Result.success();
    }
    @PostMapping("/photos/tickets") @Transactional
    public Result<?> ticket(@RequestBody Ticket body){
        var a=access.actor();var v=visits.execute(a,body.visitId());
        var t=verify(a,v,body.taskId(),body.phase());
        var request=new CareRequests(access,a.id(),required(body.requestId(),64),"ticket");String photo=request.begin(body);
        if(photo==null){
            photo="P"+UUID.randomUUID().toString().replace("-","").substring(0,18).toUpperCase(Locale.ROOT);
            var at=now();access.db.update("""
              INSERT INTO care_ticket(photo_id,actor_id,actor_name,visit_id,task_id,phase,assignment_version,issued,expires)
              VALUES(?,?,?,?,?,?,?,?,?)
              """,photo,a.id(),a.name(),body.visitId(),body.taskId(),body.phase(),v.get("assignment_version"),at,at.plusMinutes(5));
            request.finish(photo);
        }
        var ticket=access.one("SELECT * FROM care_ticket WHERE photo_id=?",photo);
        return Result.success(Map.of("photoId",photo,"line",line(ticket),"caption",caption(ticket,t),"expires",ticket.get("expires")));
    }
    private String line(Map<String,Object> ticket){
        return "朝夕护行———"+ticket.get("actor_name")+"——"+time(ticket,"issued").format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))+"——"+ticket.get("photo_id");
    }
    private String caption(Map<String,Object> ticket,Map<String,Object> task){
        return task.get("name")+" · 劳动"+("BEFORE".equals(ticket.get("phase"))?"前":"后");
    }
    @PostMapping("/photos") @Transactional
    public Result<?> upload(@RequestParam long visitId,@RequestParam String item,@RequestPart MultipartFile file,
            @RequestParam(required=false) String photoId,@RequestParam(required=false) String requestId,
            @RequestParam(required=false) String replaces,@RequestParam(required=false) String reason){
        var a=access.actor();var v=visits.execute(a,visitId);
        long elder=number(v,"elder_id");
        check(VisitService.ITEMS.contains(item) && !access.find("SELECT id FROM care_visit_item WHERE visit_id=? AND item=? AND is_deleted=0",visitId,item).isEmpty(),"不在计划内的项目");
        if(!item.equals("CLEAN") || number(v,"proof_version")<2){
            state(VisitService.active(v));allow(permitted(elder,0,item));
            var f=files.store(folder(visitId,item),file,true);
            access.db.update("INSERT INTO care_photo(visit_id,item,actor_id,storage_key,mime) VALUES(?,?,?,?,?) ON DUPLICATE KEY UPDATE id=id",visitId,item,a.id(),f.key(),f.type());
            return Result.success();
        }
        var ticket=access.one("SELECT * FROM care_ticket WHERE photo_id=? AND visit_id=? AND actor_id=? FOR UPDATE",required(photoId,48),visitId,a.id());
        allow(permitted(elder,0,item));required(requestId,64);
        if(ticket.get("upload_request")!=null){state(requestId.equals(ticket.get("upload_request")));return receipt(photoId);}
        check(time(ticket,"expires").isAfter(now()) && number(ticket,"assignment_version")==number(v,"assignment_version"),"凭据已过期，请重新拍摄");
        long task=number(ticket,"task_id");String phase=str(ticket,"phase");var t=verify(a,v,task,phase);
        var image=EvidenceImage.render(file,line(ticket),caption(ticket,t));
        check(access.find("SELECT id FROM care_photo WHERE content_hash=?",image.hash()).isEmpty(),"照片内容重复，请核实后重拍");
        if(replaces!=null)state(access.db.update("UPDATE care_photo SET replaced_by=?,replaced_reason=? WHERE photo_id=? AND visit_id=? AND task_id=? AND phase=? AND replaced_by IS NULL AND is_deleted=0",photoId,required(reason,500),replaces,visitId,task,phase)==1);
        var f=files.storeBytes(folder(visitId,item),image.jpeg(),photoId+".jpg","image/jpeg");
        access.db.update("""
          INSERT INTO care_photo(visit_id,item,actor_id,storage_key,mime,photo_id,task_id,phase,captured_at,content_hash)
          VALUES(?,?,?,?,?,?,?,?,?,?)
          """,visitId,item,a.id(),f.key(),f.type(),ticket.get("photo_id"),task,phase,ticket.get("issued"),image.hash());
        access.db.update("UPDATE care_ticket SET upload_request=? WHERE photo_id=?",requestId,photoId);
        return receipt(photoId);
    }
    private Result<?> receipt(String id){return Result.success(access.one("SELECT photo_id photoId,phase,captured_at,create_time FROM care_photo WHERE photo_id=? AND is_deleted=0",id));}
    @GetMapping("/photos/{id}")
    public ResponseEntity<byte[]> download(@PathVariable String id){
        var a=access.actor();var p=access.one("SELECT * FROM care_photo WHERE "+(id.matches("[0-9]+")?"id=? AND photo_id IS NULL":"photo_id=?")+" AND is_deleted=0 AND replaced_by IS NULL",id);
        long visit=number(p,"visit_id");var v=visits.read(a,visit,false);String item=str(p,"item");
        allow(visible(a,number(v,"elder_id"),item));
        access.audit(a,"查看服务照片","服务 #"+visit+" 照片 #"+id);
        return files.read(folder(visit,item),str(p,"storage_key"),str(p,"mime"));
    }

    @PostMapping("/consents/family") @Transactional
    public Result<Void> familyConsent(@RequestBody Consent c){
        var a=access.actor();allow(a.family() && c.familyUserId()==null && !c.granted());access.lock(c.elderId());access.require(a,c.elderId());
        check(Set.of("MEDICAL","ADVICE","CONFIRM").contains(c.item()),"资料类型无效");
        state(permitted(c.elderId(),a.id(),c.item())!=c.granted());
        access.db.update("INSERT INTO care_consent(elder_id,family_user_id,item,granted,actor_id,evidence) VALUES(?,?,?,?,?,?)",c.elderId(),a.id(),c.item(),c.granted(),a.id(),required(c.evidence(),500));
        access.audit(a,c.granted()?"家属授权":"家属撤回授权","老人 #"+c.elderId()+" 项目 "+c.item());
        return Result.success();
    }
}
