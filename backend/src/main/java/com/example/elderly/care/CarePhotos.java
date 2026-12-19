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
        var row=access.find("SELECT granted+0 AS allowed FROM care_consent WHERE elder_id=? AND family_user_id=? AND item=? AND is_deleted=0 ORDER BY id DESC LIMIT 1",elder,family,item);
        return number(row,"allowed")==1;
    }
    @GetMapping("/consents")
    public Result<Map<String,Object>> consents(@RequestParam long elderId){
        var a=access.actor();a.manage();access.require(a,elderId);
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
        var a=access.actor();a.manage();access.lock(c.elderId());access.require(a,c.elderId());
        check(c.item()!=null && VisitService.ITEMS.contains(c.item()),"服务项目无效");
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
    @PostMapping("/photos") @Transactional
    public Result<Void> upload(@RequestParam long visitId,@RequestParam String item,@RequestPart MultipartFile file){
        var a=access.actor();var v=visits.execute(a,visitId);state(VisitService.active(v));
        long elder=number(v,"elder_id");
        check(VisitService.ITEMS.contains(item) && !access.find("SELECT id FROM care_visit_item WHERE visit_id=? AND item=? AND is_deleted=0",visitId,item).isEmpty(),"不在计划内的项目");
        allow(permitted(elder,0,item));
        var f=files.store(folder(visitId,item),file,true);
        access.db.update("INSERT INTO care_photo(visit_id,item,actor_id,storage_key,mime) VALUES(?,?,?,?,?) ON DUPLICATE KEY UPDATE id=id",visitId,item,a.id(),f.key(),f.type());
        return Result.success();
    }
    @GetMapping("/photos/{id}")
    public ResponseEntity<byte[]> download(@PathVariable long id){
        var a=access.actor();var p=access.one("SELECT * FROM care_photo WHERE id=? AND is_deleted=0",id);
        long visit=number(p,"visit_id");var v=visits.read(a,visit,false);String item=str(p,"item");
        if(a.family())allow(permitted(number(v,"elder_id"),a.id(),item));
        return files.read(folder(visit,item),str(p,"storage_key"),str(p,"mime"));
    }
}
