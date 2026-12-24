package com.example.elderly.care;

import com.example.elderly.common.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.time.*;
import java.util.*;
import static com.example.elderly.care.CareAccess.*;

@RestController
@RequiredArgsConstructor
public class CameraMonitor {
    private final CareAccess access;
    private final CareSettings settings;
    private final CareNotices notices;
    private final AlarmFlow flow;
    public record Start(long deviceId,int cameraIndex,boolean sample){}
    public record Pulse(String worker,String taskId,long frames,long analyzed,String model,String fault,boolean finished){}
    public record Signal(String worker,String taskId,String serial,long bindingVersion,String source,String session,
                         String eventId,long occurredMs,long delayMs,String model){}
    private Actor admin(){var a=access.actor();allow(a.role().equals("admin"));return a;}
    private boolean configured(){return settings.isMonitorEnabled() && settings.getMonitorKey().length()>=32;}
    @GetMapping("/api/care/monitors")
    public Result<?> list(){
        admin();return Result.success(Map.of("enabled",configured(),"sampleElder",Objects.requireNonNullElse(settings.getSampleElder(),0L),
            "devices",access.db.queryForList("SELECT CAST(id AS CHAR) id,device_sn,location,bind_elder_id,bind_elder_name FROM device WHERE device_type='CAMERA' AND status='ONLINE' AND bind_elder_id IS NOT NULL"),
            "tasks",access.db.queryForList("""
                SELECT m.*,(SELECT COUNT(*) FROM care_camera_event e WHERE e.task_id=m.id AND e.alert_id IS NOT NULL) events,
                  (SELECT COUNT(*) FROM care_camera_event e WHERE e.task_id=m.id AND e.issue IS NOT NULL) issues
                FROM care_camera m ORDER BY m.started DESC LIMIT 20
                """)));
    }
    @PostMapping("/api/care/monitors") @Transactional
    public Result<String> start(@RequestBody Start cmd){
        var a=admin();check(configured(),"请先配置采集服务");
        var d=access.one("SELECT * FROM device WHERE id=? AND device_type='CAMERA' AND status='ONLINE' AND bind_elder_id IS NOT NULL FOR UPDATE",cmd.deviceId());
        long elder=number(d,"bind_elder_id");access.require(a,elder);
        allow(cmd.sample()?settings.isDemo() && Objects.equals(settings.getSampleElder(),elder):settings.getSampleElder()==null);
        check(cmd.cameraIndex()>=0 && cmd.cameraIndex()<=20,"索引超出范围");
        state(access.find("SELECT id FROM care_camera WHERE active_slot=1 FOR UPDATE").isEmpty());
        String id=UUID.randomUUID().toString();
        access.db.update("INSERT INTO care_camera(id,device_id,serial,camera_index,binding_version,elder_id,location,source,actor_id) VALUES(?,?,?,?,?,?,?,?,?)",
            id,cmd.deviceId(),required(str(d,"device_sn"),100),cmd.cameraIndex(),d.get("binding_version"),elder,required(str(d,"location"),255),cmd.sample()?"SAMPLE":"CAMERA",a.id());
        access.audit(a,"启动监测",id);return Result.success(id);
    }
    @PostMapping("/api/care/monitors/{id}/stop") @Transactional
    public Result<Void> stop(@PathVariable String id){
        var a=admin();state(access.db.update("UPDATE care_camera SET stopped=NOW(3) WHERE id=? AND stopped IS NULL",id)==1);
        access.audit(a,"停止监测",id);return Result.success();
    }
    private boolean bound(Map<String,Object> m){
        return !access.find("""
          SELECT d.id FROM device d JOIN elder e ON e.id=d.bind_elder_id AND e.deleted=0
          WHERE d.id=? AND d.device_type='CAMERA' AND d.status='ONLINE' AND d.device_sn=? AND d.location=?
            AND d.bind_elder_id=? AND d.binding_version=? FOR UPDATE
          """,m.get("device_id"),m.get("serial"),m.get("location"),m.get("elder_id"),m.get("binding_version")).isEmpty();
    }
    private void fault(String id,String reason){
        access.db.update("UPDATE care_camera SET fault=?,stopped=COALESCE(stopped,NOW(3)) WHERE id=?",reason,id);
        for(long user:notices.admins())notices.send(user,"camera:"+id,"监测异常，请立即核查设备和现场情况","/home/device");
    }
    @Scheduled(fixedDelayString="${care.scan-ms:15000}") @Transactional
    public void scan(){
        if(!settings.isEnabled() || !configured())return;
        var m=access.find("SELECT * FROM care_camera WHERE active_slot=1 FOR UPDATE");
        if(m.isEmpty())return;
        var limit=now().minusSeconds(45);
        if(!bound(m))fault(str(m,"id"),"设备或绑定已失效");
        else if(time(m,"started").isBefore(limit) && List.of("heartbeat","captured","analyzed").stream().anyMatch(k->time(m,k)==null || time(m,k).isBefore(limit)))
            fault(str(m,"id"),"采集、推理或上报中断，请人工核查");
    }
    @PostMapping("/internal/care/heartbeat") @Transactional
    public Result<?> heartbeat(@RequestAttribute("care.collector") boolean machine,@RequestBody Pulse p){
        allow(machine && configured());required(p.worker(),64);
        var m=access.find("SELECT * FROM care_camera WHERE active_slot=1 FOR UPDATE");
        if(m.isEmpty() || m.get("worker")!=null && !p.worker().equals(m.get("worker")))return Result.success();
        String id=str(m,"id");
        if(!bound(m)){fault(id,"设备绑定已变化");return Result.success();}
        if(p.taskId()!=null && !p.taskId().equals(id))return Result.success();
        if(p.fault()!=null){fault(id,required(p.fault(),255));return Result.success();}
        if(p.taskId()!=null){
            state(m.get("model")==null || m.get("model").equals(p.model()));
            access.db.update("""
              UPDATE care_camera SET captured=IF(frames<?,NOW(),captured),analyzed=IF(inferences<?,NOW(),analyzed),
                frames=?,inferences=?,model=?,heartbeat=NOW(),stopped=IF(?,NOW(3),NULL) WHERE id=?
              """,p.frames(),p.analyzed(),p.frames(),p.analyzed(),required(p.model(),100),p.finished(),id);
        } else access.db.update("UPDATE care_camera SET worker=?,heartbeat=NOW() WHERE id=?",p.worker(),id);
        if(p.finished())return Result.success();
        return Result.success(Map.of("taskId",id,"serial",m.get("serial"),"cameraIndex",m.get("camera_index"),"bindingVersion",m.get("binding_version"),"source",m.get("source")));
    }
    @PostMapping("/internal/care/camera-events") @Transactional
    public Result<?> event(@RequestAttribute("care.collector") boolean machine,@RequestBody Signal s){
        allow(machine && configured());
        var m=access.one("SELECT * FROM care_camera WHERE id=? FOR UPDATE",s.taskId());
        allow(required(s.worker(),64).equals(m.get("worker")) && required(s.serial(),100).equals(m.get("serial")) && required(s.source(),12).equals(m.get("source")));
        var old=access.find("SELECT CAST(alert_id AS CHAR) alertId,issue FROM care_camera_event WHERE task_id=? AND session_id=? AND event_id=? AND serial=?",s.taskId(),required(s.session(),64),required(s.eventId(),64),s.serial());
        if(!old.isEmpty())return Result.success(old);
        var at=Instant.ofEpochMilli(s.occurredMs()).atZone(ZONE).toLocalDateTime();
        boolean valid=bound(m) && number(m,"binding_version")==s.bindingVersion() && required(s.model(),100).equals(m.get("model")) &&
            !at.isBefore(time(m,"started")) && !at.isAfter(now().plusSeconds(2)) && (m.get("stopped")==null || !at.isAfter(time(m,"stopped"))) &&
            (!s.source().equals("SAMPLE") || settings.isDemo() && Objects.equals(settings.getSampleElder(),number(m,"elder_id")));
        Long id=null;String issue=null;
        if(valid){
            long elder=number(m,"elder_id");var e=access.one("SELECT * FROM care_resident WHERE id=?",elder);
            id=access.insert("""
                INSERT INTO alert(elder_id,elder_name,alert_type,level,description,alert_time,location,status,contact_phone,model_version)
                VALUES(?,?,'FALL','high',?,?,?,'pending',?,?)
                """,elder,e.get("name"),s.source().equals("SAMPLE")?"样例分析 · 疑似跌倒":"居住区域检测到疑似跌倒，正在核实",at,m.get("location"),e.get("phone"),s.model());
            flow.start(id,elder,s.source(),null,null);
        }else{issue="绑定版本、模型或事件时间异常，未向家庭发布";fault(s.taskId(),issue);}
        access.db.update("INSERT INTO care_camera_event(task_id,session_id,event_id,serial,model,occurred,delay_ms,alert_id,issue) VALUES(?,?,?,?,?,?,?,?,?)",
            s.taskId(),s.session(),s.eventId(),s.serial(),s.model(),at,s.delayMs(),id,issue);
        access.db.update("UPDATE care_camera SET reported=NOW() WHERE id=?",s.taskId());
        return Result.success(id==null?Map.of("issue",issue):Map.of("alertId",id.toString()));
    }
}
