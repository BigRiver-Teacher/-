package com.example.elderly.care;

import com.example.elderly.common.Result;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.service.PrivateFiles;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.*;

import static com.example.elderly.care.CareAccess.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/care/cases")
public class CareCases implements WorkItem.Source {
    private final CareAccess access;
    private final CareNotices notices;
    private final CareSettings settings;
    private final PrivateFiles files;
    private final VisitService visits;

    public record CaseCommand(String action, String note, Long expertUser, LocalDateTime due,
                              Long adviceId, Long taskId, String taskKind, String title, Long assignee,
                              LocalDateTime taskDue, Integer version, String requestId) {}

    private static String link(long id) {
        return "/care/cases/" + id;
    }

    private Map<String,Object> read(Actor actor, long id, boolean lock) {
        var args = new ArrayList<Object>();
        args.add(id);
        String where = access.caseScope(actor, args);
        var row = access.find("SELECT c.* FROM care_case c WHERE c.id=? AND " + where +
            (lock ? " FOR UPDATE" : ""), args.toArray());
        allow(!row.isEmpty());
        return row;
    }

    private boolean medical(Actor actor, Map<String,Object> row) {
        if (actor.family()) return access.consent(number(row,"elder_id"), actor.id(), "MEDICAL");
        if (actor.worker()) return number(row,"owner_id") == actor.id();
        return actor.role().equals("supervisor") ||
            actor.role().equals("admin") && settings.getMedicalAdminIds().contains(actor.id());
    }

    private void log(long id, Actor actor, String action, long version, String note, Long ref, boolean share) {
        access.db.update("""
            INSERT INTO care_case_log(case_id,actor_id,actor_name,action,version,note,ref_id,public_to_family)
            VALUES(?,?,?,?,?,?,?,?)
            """, id,actor.id(),actor.name(),action,version,note,ref,share);
    }

    @GetMapping("/{id}")
    public Result<?> detail(@PathVariable long id) {
        var actor = access.actor();
        var row = read(actor,id,false);
        long elder = number(row,"elder_id");
        boolean owner = actor.worker() && actor.id() == number(row,"owner_id");
        boolean coordinator = actor.manager() || owner;
        boolean canConfirm = actor.family() && access.consent(elder,actor.id(),"CONFIRM");
        boolean canMedical = medical(actor,row);
        boolean canAdvice = !actor.family() || access.consent(elder,actor.id(),"ADVICE");
        boolean canPlan = !actor.expert() && (!actor.family() || canConfirm || canAdvice);
        var out = new LinkedHashMap<String,Object>();
        out.put("id",id);
        out.put("elderId",elder);
        out.put("alertId",str(row,"alert_id"));
        out.put("name",access.one("SELECT name FROM elder WHERE id=?",elder).get("name"));
        out.put("state",row.get("state"));
        out.put("planVersion",row.get("plan_version"));
        out.put("canConfirm",canConfirm);
        out.put("canPlan",canPlan);
        out.put("canMedical",canMedical);
        out.put("canCoordinate",coordinator);
        out.put("canReviewMaterial",canMedical && actor.manager());
        out.put("canAssign",actor.manager());
        if (coordinator) {
            out.put("ownerId",row.get("owner_id"));
            out.put("nextContact",row.get("next_contact"));
            out.put("caregivers",access.db.queryForList("""
                SELECT DISTINCT user_id id,name FROM care_active_relation WHERE elder_id=? ORDER BY name
                """,elder));
        }
        if (actor.manager()) {
            out.put("experts",access.db.queryForList("""
                SELECT DISTINCT x.user_id id,x.name FROM expert x JOIN elder_expert r ON r.expert_id=x.id
                JOIN user u ON u.id=x.user_id AND u.status='active' AND u.deleted=0
                WHERE x.status='ACTIVE' AND r.elder_id=? AND r.is_deleted=0 ORDER BY x.name
                """,elder));
        }
        if (actor.expert() || coordinator) {
            out.put("expertUser",row.get("expert_user"));
            out.put("expertDue",row.get("expert_due"));
            out.put("adviceId",row.get("advice_id"));
            out.put("event",access.one("""
                SELECT alert_time,verified_as,handle_note,handover_note FROM alert WHERE id=? AND elder_id=?
                """,row.get("alert_id"),elder));
        }
        if (canAdvice) {
            out.put("adviceStatus",row.get("advice_status"));
            if ("RECEIVED".equals(row.get("advice_status")) || actor.expert() || actor.manager())
                out.put("advice",row.get("advice"));
        }
        if (canMedical) {
            out.put("materialStatus",row.get("material_status"));
            out.put("materials",access.db.queryForList("""
                SELECT id,institution,visited,kind,reviewed_at,created FROM care_material
                WHERE case_id=? AND purged_at IS NULL ORDER BY id
                """,id));
        }
        if (canPlan) {
            var tasks = access.db.queryForList("""
                SELECT t.id,t.version,t.kind,t.title,t.due,t.result,t.completed,t.assignee,t.visit_id,t.follow_id,
                    u.real_name assigneeName FROM care_case_task t LEFT JOIN user u ON u.id=t.assignee
                WHERE t.case_id=? ORDER BY t.version DESC,t.id
                """,id);
            for (var task: tasks) {
                task.put("canComplete", actor.worker() && actor.id()==number(task,"assignee") &&
                    "ACTIVE".equals(row.get("state")) && number(row,"plan_version")==number(task,"version") &&
                    task.get("completed")==null && task.get("visit_id")==null && task.get("follow_id")==null);
                if (actor.family()) {
                    task.remove("assignee");
                    task.remove("result");
                    task.remove("visit_id");
                    task.remove("follow_id");
                }
            }
            out.put("tasks", tasks);
        }
        var logs = access.db.queryForList("""
            SELECT action,version,note,created,actor_name,public_to_family FROM care_case_log
            WHERE case_id=? ORDER BY id
            """,id);
        logs.removeIf(entry -> {
            String action = str(entry,"action");
            if (actor.expert()) return !Set.of("OPEN","ASSIGN_EXPERT","ADVICE","RETURN_ADVICE","APPROVE_ADVICE").contains(action);
            if (action.startsWith("MATERIAL") && !canMedical) return true;
            if (actor.family()) {
                if (number(entry,"public_to_family")!=1 || "ADVICE".equals(action)) return true;
                if (action.contains("PLAN") && !canPlan) return true;
                if (action.contains("ADVICE") && !canAdvice) return true;
            }
            return !coordinator && !actor.family() && !Set.of("OPEN","PLAN","APPROVE_PLAN").contains(action);
        });
        logs.forEach(entry -> entry.remove("public_to_family"));
        out.put("timeline", logs);
        return Result.success(out);
    }

    @PostMapping("/{id}/actions")
    @Transactional
    public Result<Void> action(@PathVariable long id, @RequestBody CaseCommand cmd) {
        var actor = access.actor();
        var row = read(actor,id,true);
        long elder = number(row,"elder_id");
        long version = number(row,"plan_version");
        boolean owner = actor.worker() && number(row,"owner_id")==actor.id();
        String action = required(cmd.action(),32);
        String note = required(cmd.note(),1000);
        var request = new CareRequests(access,actor.id(),required(cmd.requestId(),64),"case:"+id);
        if (request.begin(cmd)!=null) return Result.success();
        String current = str(row,"state");
        state(!current.equals("ARCHIVED") || action.equals("ADDENDUM"));
        Long ref = cmd.taskId();
        boolean share = false;
        switch (action) {
            case "ASSIGN_EXPERT" -> {
                allow(actor.manager());
                check(cmd.expertUser()!=null && cmd.due()!=null && cmd.due().isAfter(now()), "请选择专家及有效答复期限");
                allow(!access.find("""
                    SELECT x.id FROM expert x JOIN elder_expert r ON r.expert_id=x.id
                    JOIN user u ON u.id=x.user_id AND u.status='active' AND u.deleted=0 AND u.role='expert'
                    WHERE x.user_id=? AND x.status='ACTIVE' AND r.elder_id=? AND r.is_deleted=0
                    """,cmd.expertUser(),elder).isEmpty());
                access.db.update("""
                    UPDATE care_case SET expert_user=?,expert_due=?,advice_status='PENDING',advice=NULL,advice_id=NULL WHERE id=?
                    """,cmd.expertUser(),cmd.due(),id);
                ref = cmd.expertUser();
                notices.send(ref,"case:"+id+":expert:"+cmd.requestId(),"有新的事件建议待回复",link(id));
            }
            case "ADVICE" -> {
                allow(actor.expert() && actor.id()==number(row,"expert_user"));
                state("PENDING".equals(row.get("advice_status")));
                long adviceId = access.insert("""
                    INSERT INTO care_case_log(case_id,actor_id,actor_name,action,version,note)
                    VALUES(?,?,?,'ADVICE',?,?)
                    """,id,actor.id(),actor.name(),version,note);
                access.db.update("UPDATE care_case SET advice_status='REVIEW',advice_id=?,advice=? WHERE id=?",adviceId,note,id);
                notices.managers(elder,"case:"+id+":advice:"+adviceId,"专家已提交照护建议，请复核",link(id),true);
                request.finish("OK");
                return Result.success();
            }
            case "APPROVE_ADVICE", "RETURN_ADVICE" -> {
                allow(actor.manager());
                state("REVIEW".equals(row.get("advice_status")) && cmd.adviceId()!=null && cmd.adviceId()==number(row,"advice_id"));
                boolean approved = action.equals("APPROVE_ADVICE");
                access.db.update("UPDATE care_case SET advice_status=? WHERE id=?",approved?"RECEIVED":"PENDING",id);
                ref = cmd.adviceId();
                if (approved) notices.send(number(row,"owner_id"),"case:"+id+":approved:"+ref,"专家建议已复核，请跟进",link(id));
                else notices.send(number(row,"expert_user"),"case:"+id+":return:"+ref,"请补充事件建议",link(id));
            }
            case "PLAN" -> {
                allow(actor.manager() || owner);
                state(cmd.version()!=null && cmd.version()==version);
                check(cmd.taskDue()!=null && cmd.taskDue().isAfter(now()) && cmd.assignee()!=null,"请核对执行人和截止时间");
                check(Set.of("CALL","VISIT","REVIEW").contains(required(cmd.taskKind(),16)),"请选择有效任务类型");
                var person = access.find("""
                    SELECT r.caregiver_id FROM care_active_relation r JOIN care_resident e ON e.id=r.elder_id
                    AND r.community=e.community WHERE r.elder_id=? AND r.user_id=?
                    """,elder,cmd.assignee());
                allow(!person.isEmpty());
                if (current.equals("ACTIVE")) {
                    state(access.find("""
                        SELECT id FROM care_case_task WHERE case_id=? AND version=? AND completed IS NULL
                        """,id,version).isEmpty());
                }
                state(Set.of("DRAFT","REVISING","ACTIVE","PLAN_PENDING","PLAN_REVIEW").contains(current));
                state(Set.of("RECEIVED","NO_RESPONSE").contains(str(row,"advice_status")));
                version++;
                access.db.update("UPDATE care_case SET plan_version=?,state='PLAN_PENDING',next_contact=NULL WHERE id=?",version,id);
                ref = access.insert("""
                    INSERT INTO care_case_task(case_id,version,kind,title,assignee,due) VALUES(?,?,?,?,?,?)
                    """,id,version,cmd.taskKind(),required(cmd.title(),255),cmd.assignee(),cmd.taskDue());
                share = true;
            }
            case "CONFIRM_PLAN", "DECLINE_PLAN" -> {
                allow(actor.family() && access.consent(elder,actor.id(),"CONFIRM"));
                state(current.equals("PLAN_PENDING") && cmd.version()!=null && cmd.version()==version);
                boolean agree = action.equals("CONFIRM_PLAN");
                if (!agree) check(cmd.due()!=null && cmd.due().isAfter(now()),"请约定再次联系时间");
                access.db.update("UPDATE care_case SET state=?,next_contact=? WHERE id=?",agree?"PLAN_REVIEW":"REVISING",agree?null:cmd.due(),id);
                notices.managers(elder,"case:"+id+":family:"+version,"家属已反馈照护计划，请跟进",link(id),false);
                share = true;
            }
            case "APPROVE_PLAN" -> {
                allow(actor.manager());
                state(current.equals("PLAN_REVIEW") && cmd.version()!=null && cmd.version()==version);
                var task = access.one("SELECT * FROM care_case_task WHERE case_id=? AND version=? FOR UPDATE",id,version);
                var due = time(task,"due");
                check(due.isAfter(now()),"任务已过期，请重新协商");
                long assignee = number(task,"assignee");
                var person = access.one("SELECT caregiver_id FROM care_active_relation WHERE elder_id=? AND user_id=?",elder,assignee);
                if ("VISIT".equals(task.get("kind"))) {
                    var resident = access.resident(actor,elder);
                    var plan = new VisitService.Plan(elder,due,due.plusMinutes(30),str(resident,"address"),
                        List.of("HEALTH"),str(task,"title"),null,number(person,"caregiver_id"),null,null);
                    access.lock(elder);
                    long visit = visits.create(plan,actor,resident,new CareRequests(access,actor.id(),null,"case-visit"),null);
                    access.db.update("UPDATE care_case_task SET visit_id=? WHERE id=?",visit,task.get("id"));
                } else {
                    var follow = access.find("SELECT id,handler_id,task_date FROM schedule_task WHERE business_type='FOLLOW' AND business_id=? AND task_status='pending' AND is_deleted=0 FOR UPDATE",row.get("alert_id"));
                    if ("CALL".equals(task.get("kind")) && !follow.isEmpty()) {
                        check(number(follow,"handler_id")==assignee,"已有应急回访，请核对责任人");
                        access.db.update("UPDATE care_case_task SET follow_id=?,due=LEAST(due,?) WHERE id=?",follow.get("id"),follow.get("task_date"),task.get("id"));
                    } else {
                        long scheduleId = access.insert("""
                            INSERT INTO schedule_task(task_code,task_type,elder_id,elder_name,priority,task_status,trigger_reson,relate_alert_code,handler_id,assigned_user_id,task_date,business_type,business_id,initiator_id)
                            SELECT CONCAT('CASE-',t.id),CONCAT('CASE_',t.kind),c.elder_id,e.name,'important','pending',t.title,c.alert_id,t.assignee,t.assignee,t.due,'CASE',t.id,?
                            FROM care_case_task t JOIN care_case c ON c.id=t.case_id JOIN elder e ON e.id=c.elder_id WHERE t.id=?
                            """,actor.id(),task.get("id"));
                        access.db.update("UPDATE care_case_task SET schedule_task_id=? WHERE id=?",scheduleId,task.get("id"));
                    }
                }
                access.db.update("UPDATE care_case SET state='ACTIVE' WHERE id=?",id);
                notices.send(assignee,"case:"+id+":task:"+version,"有新的照护跟进任务",link(id));
                ref = number(task,"id");
            }
            case "COMPLETE_TASK" -> {
                allow(actor.worker());
                state(current.equals("ACTIVE") && cmd.taskId()!=null && access.db.update("""
                    UPDATE care_case_task SET result=?,completed=NOW()
                    WHERE id=? AND case_id=? AND version=? AND assignee=? AND completed IS NULL AND visit_id IS NULL AND follow_id IS NULL
                    """,note,cmd.taskId(),id,version,actor.id())==1);
                state(access.db.update("UPDATE schedule_task SET task_status='completed',complete_time=NOW(),handler_id=?,handler=?,handle_result=LEFT(?,500) WHERE business_type='CASE' AND business_id=? AND task_status='pending' AND is_deleted=0",actor.id(),actor.name(),note,cmd.taskId())==1);
            }
            case "MATERIAL_NONE" -> {
                allow(actor.manager() || owner);
                state(access.db.update("UPDATE care_case SET material_status='NONE' WHERE id=? AND material_status='PENDING'",id)==1);
            }
            case "NO_RESPONSE" -> {
                allow(actor.manager() || owner);
                state("PENDING".equals(row.get("advice_status")));
                check(row.get("expert_due")==null || !time(row,"expert_due").isAfter(now()),"尚在专家答复期限内");
                access.db.update("UPDATE care_case SET advice_status='NO_RESPONSE' WHERE id=?",id);
            }
            case "ARCHIVE" -> {
                allow(actor.manager());
                state(current.equals("ACTIVE") && version>0);
                check(Set.of("RECEIVED","NO_RESPONSE").contains(str(row,"advice_status")) &&
                    Set.of("NONE","REVIEWED").contains(str(row,"material_status")),"建议或医疗材料状态未明确");
                state(access.find("SELECT id FROM care_case_task WHERE case_id=? AND version=? AND completed IS NULL",id,version).isEmpty());
                access.db.update("UPDATE care_case SET state='ARCHIVED',archived=NOW() WHERE id=?",id);
            }
            case "ADDENDUM" -> {
                allow(actor.manager() || owner);
                state(current.equals("ARCHIVED"));
            }
            default -> throw new BusinessException(400,"未知照护档案动作");
        }
        log(id,actor,action,version,note,ref,share);
        request.finish("OK");
        return Result.success();
    }

    @PostMapping("/{id}/materials")
    @Transactional
    public Result<?> material(@PathVariable long id, @RequestParam String institution,
                              @RequestParam LocalDateTime visited, @RequestParam String kind,
                              @RequestPart MultipartFile file) {
        var actor = access.actor();
        var row = read(actor,id,true);
        allow(medical(actor,row));
        String origin = required(institution,150);
        check(!visited.isAfter(now()) && Set.of("DISCHARGE","TREATMENT","PRESCRIPTION","OTHER").contains(kind),
            "请核对就诊时间和材料类型");
        var saved = files.store("medical/"+id,file,false);
        var prior = access.find("""
            SELECT id,institution,visited,kind FROM care_material
            WHERE case_id=? AND storage_key=? AND purged_at IS NULL
            """,id,saved.key());
        if (!prior.isEmpty()) {
            check(origin.equals(prior.get("institution")) && kind.equals(prior.get("kind")) &&
                visited.withNano(0).equals(time(prior,"visited")),"材料已经登记，请核对来源");
            return Result.success(prior);
        }
        long material = access.insert("""
            INSERT INTO care_material(case_id,actor_id,institution,visited,kind,storage_key,mime)
            VALUES(?,?,?,?,?,?,?)
            """,id,actor.id(),origin,visited.withNano(0),kind,saved.key(),saved.type());
        boolean archived = "ARCHIVED".equals(row.get("state"));
        if (!archived) access.db.update("UPDATE care_case SET material_status='RECORDED' WHERE id=?",id);
        log(id,actor,archived?"MATERIAL_ADDENDUM":"MATERIAL",number(row,"plan_version"),origin,material,true);
        return Result.success(Map.of("id",material,"institution",origin,"visited",visited.withNano(0),"kind",kind));
    }

    @PostMapping("/{id}/materials/{material}/review")
    @Transactional
    public Result<Void> review(@PathVariable long id, @PathVariable long material, @RequestBody CaseCommand cmd) {
        var actor = access.actor();
        var row = read(actor,id,true);
        allow(actor.manager() && medical(actor,row));
        var request = new CareRequests(access,actor.id(),required(cmd.requestId(),64),"material:"+id+":"+material);
        if (request.begin(cmd)!=null) return Result.success();
        state(access.db.update("""
            UPDATE care_material SET reviewed_by=?,reviewed_at=NOW()
            WHERE id=? AND case_id=? AND reviewed_at IS NULL AND purged_at IS NULL
            """,actor.id(),material,id)==1);
        access.db.update("""
            UPDATE care_case SET material_status='REVIEWED'
            WHERE id=? AND state<>'ARCHIVED' AND NOT EXISTS (
                SELECT 1 FROM care_material WHERE case_id=? AND reviewed_at IS NULL AND purged_at IS NULL)
            """,id,id);
        log(id,actor,"MATERIAL_REVIEW",number(row,"plan_version"),required(cmd.note(),1000),material,false);
        request.finish("OK");
        return Result.success();
    }

    @GetMapping("/{id}/materials/{material}")
    public ResponseEntity<byte[]> download(@PathVariable long id,@PathVariable long material) {
        var actor = access.actor();
        allow(medical(actor,read(actor,id,false)));
        var document = access.one("SELECT storage_key,mime FROM care_material WHERE id=? AND case_id=? AND purged_at IS NULL",material,id);
        access.audit(actor,"查看医疗材料","照护档案 #"+id+" 材料 #"+material);
        return files.read("medical/"+id,str(document,"storage_key"),str(document,"mime"));
    }

    @Override
    public void collect(Actor actor, Set<Long> elders, List<WorkItem> items) {
        if (elders.isEmpty()) return;
        var args = new ArrayList<Object>();
        var cases = access.db.queryForList("""
            SELECT c.*,e.name,t.title,t.assignee,t.completed,t.due,t.follow_id,t.visit_id
              FROM care_case c JOIN elder e ON e.id=c.elder_id
              LEFT JOIN care_case_task t ON t.case_id=c.id AND t.version=c.plan_version
             WHERE
            """ + access.caseScope(actor,args),args.toArray());
        for (var row:cases) {
            long elder = number(row,"elder_id");
            String state = str(row,"state");
            boolean closed = state.equals("ARCHIVED");
            boolean pending = "PENDING".equals(row.get("advice_status"));
            boolean expert = actor.expert() && pending;
            boolean family = actor.family() && state.equals("PLAN_PENDING") && access.consent(elder,actor.id(),"CONFIRM");
            boolean task = state.equals("ACTIVE") && row.get("completed")==null && number(row,"assignee")==actor.id() && row.get("visit_id")==null && row.get("follow_id")==null;
            boolean manager = actor.manager() && (state.equals("PLAN_REVIEW") || "REVIEW".equals(row.get("advice_status"))
                || medical(actor,row) && "RECORDED".equals(row.get("material_status")) || pending && (row.get("expert_user")==null
                || time(row,"expert_due")!=null && time(row,"expert_due").isBefore(now()))
                || state.equals("ACTIVE") && row.get("completed")!=null);
            boolean owner = actor.worker() && number(row,"owner_id")==actor.id() && Set.of("DRAFT","REVISING").contains(state);
            boolean todo = !closed && (expert || family || manager || task || owner);
            String label = closed ? "照护已归档" : expert ? "事件建议待答复" : family ? "照护计划待确认" :
                manager ? "照护档案待核对" : task ? str(row,"title") : owner ? "协商照护计划" : "后续照护档案";
            var due = expert || manager && pending ? time(row,"expert_due") : owner ? time(row,"next_contact") : task ? time(row,"due") : null;
            items.add(WorkItem.of("CASE",row.get("id"),elder,str(row,"name"),state,label,
                time(row,"created"),due,false,"",todo,false,true,closed));
        }
    }
}
