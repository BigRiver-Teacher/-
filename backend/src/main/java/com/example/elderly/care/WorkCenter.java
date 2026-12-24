package com.example.elderly.care;

import com.example.elderly.common.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import static com.example.elderly.care.CareAccess.*;
import static com.example.elderly.care.WorkItem.of;

/** Each business module contributes live rows. No parallel task state is written. */
@RestController
@RequestMapping("/api/work-center")
@RequiredArgsConstructor
public class WorkCenter {
    private final CareAccess access;
    private final List<WorkItem.Source> sources;

    private List<WorkItem> load(){
        var a=access.actor();var ids=new HashSet<>(access.ids(a));
        List<WorkItem> items=new ArrayList<>();
        if(!a.family()){
            for(var row:access.db.queryForList("""
                SELECT s.*,v.transcript AS voice_transcript FROM schedule_task s
                LEFT JOIN resident_voice_request v ON v.task_id=s.id
                WHERE s.is_deleted=0 AND s.business_type IS NULL
                """)){
                boolean voiceTask=str(row,"task_code").startsWith("VOICE-");
                if(voiceTask && !a.manager() && !a.worker()) continue;
                Long elder=(Long)row.get("elder_id");
                boolean mine=number(row,"initiator_id")==a.id(), assigned=number(row,"handler_id")==a.id();
                boolean original=number(row,"assigned_user_id")==a.id();
                if(!a.admin() && (elder!=null?!ids.contains(elder):!mine&&!assigned&&!original)) continue;
                if(a.worker() && row.get("handler_id")!=null && !assigned && !mine && !original) continue;
                String status=str(row,"task_status").toLowerCase(Locale.ROOT);
                boolean closed=Set.of("completed","cancelled").contains(status);
                boolean can=assigned || a.manager() || (row.get("handler_id")==null && (a.worker() || mine));
                items.add(of("TASK",row.get("id"),elder,str(row,"elder_name"),status,closed?"日程已结束":"处理日程",
                    time(row,"create_time"),closed?null:time(row,"task_date"),false,
                    str(row,"trigger_reson")+(voiceTask?" · "+str(row,"voice_transcript"):""),can&&!closed,mine,assigned||original,closed&&assigned));
            }
        }
        // 未进入照护流程的告警直接交由管理端实时列表处理，不重复创建派单。
        if (a.admin()) {
            for (var row : access.db.queryForList("""
                    SELECT a.id, a.elder_id, COALESCE(NULLIF(a.elder_name,''),e.name) AS elder_name,
                           a.status,a.alert_time,a.level,a.description
                    FROM alert a LEFT JOIN care_resident e ON e.id=a.elder_id
                    WHERE a.is_deleted=0 AND a.archived_at IS NULL AND a.workflow_node IS NULL
                      AND a.status IN ('pending','processing')
                    """)) {
                boolean urgent=AlertLevelEnum.getByCode(str(row,"level")).orElse(null)==AlertLevelEnum.URGENT;
                items.add(of("GENERAL_ALERT",row.get("id"),(Long)row.get("elder_id"),str(row,"elder_name"),
                        str(row,"status"),"处理告警",time(row,"alert_time"),null,urgent,str(row,"description"),true,false,false,false));
            }
        }
        if(a.manager()){
            for(var row:access.db.queryForList("SELECT e.id,e.name,e.create_time FROM elder e LEFT JOIN care_primary p ON e.id=p.elder_id WHERE e.deleted=0 AND p.id IS NULL")){
                long id=number(row,"id");if(!ids.contains(id))continue;
                items.add(of("PRIMARY",id,id,str(row,"name"),"UNBOUND","补充主责护工",time(row,"create_time"),null,false,"",true,false,false,false));
            }
        }
        if(a.admin() || a.expert()) approvals(a,items,true);
        if(a.worker() || a.role().equals("supervisor")) approvals(a,items,false);
        if(a.expert() || a.family()){
            for(var row:access.db.queryForList("""
                SELECT c.*, (SELECT sender_id FROM message WHERE conversation_id=c.id ORDER BY id DESC LIMIT 1) sender
                FROM conversation c WHERE c.type='CONSULT' AND c.is_deleted=0 AND EXISTS(SELECT 1 FROM elder_family f WHERE f.elder_id=c.elder_id AND f.family_user_id=c.family_user_id AND f.is_deleted=0) AND (c.family_user_id=? OR c.service_user_id=?)
                """,a.id(),a.id())){
                long elder=number(row,"elder_id");
                if(a.family() && (!ids.contains(elder) || number(row,"family_user_id")!=a.id()))continue;
                if(a.expert() && number(row,"service_user_id")!=a.id())continue;
                boolean reply=number(row,"sender")==number(row,"family_user_id") && !"CLOSED".equalsIgnoreCase(str(row,"status"));
                items.add(of("CONSULT",row.get("id"),elder,str(row,"elder_name"),reply?"REPLY":"CHAT",reply?"咨询待回复":"咨询进度",
                    time(row,"last_message_time"),null,false,str(row,"last_message"),a.expert()&&reply,a.family(),true,a.expert()&&!reply));
            }
        }
        // 照护通知已对应上方业务事项，避免重复展示同一进度。
        for(var r:access.db.queryForList("SELECT id,title,content,create_time FROM notification WHERE user_id=? AND event_key IS NULL ORDER BY id DESC",a.id())){
            items.add(of("NOTICE",r.get("id"),null,"站内消息","INFO",str(r,"title"),time(r,"create_time"),null,false,str(r,"content"),false,false,true,false));
        }
        for(var source:sources) source.collect(a,ids,items);
        return items;
    }
    @GetMapping("/summary")
    public Result<Map<String,Object>> summary(){
        var all=load();var time=now();var todo=all.stream().filter(i->i.tabs().contains("todo")).toList();
        return Result.success(Map.of("total",todo.size(),"urgent",todo.stream().filter(WorkItem::urgent).count(),
            "soon",todo.stream().filter(i->i.soon(time)).count(),"overdue",todo.stream().filter(i->i.due()!=null&&!i.due().isAfter(time)).count(),
            "today",todo.stream().filter(i->(i.due()!=null?i.due():i.created())!=null && (i.due()!=null?i.due():i.created()).toLocalDate().equals(time.toLocalDate())).count(),
            "done",all.stream().filter(i->i.tabs().contains("done")).count(),"serverTime",time));
    }
    @GetMapping("/items")
    public Result<PageResult<WorkItem>> items(@RequestParam(defaultValue="todo") String tab,
            @RequestParam(required=false) String type,@RequestParam(required=false) Long elderId,
            @RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size){
        check(page>0 && size>0 && size<=200 && List.of("todo","mine","related","done").contains(tab),"分页或分类无效");
        var time=now();var unique=new LinkedHashMap<String,WorkItem>();
        for(var item:load()) if(item.tabs().contains(tab) && (type==null || type.isBlank() || type.equals(item.type()))
                && (elderId==null || elderId.equals(item.elderId())))unique.putIfAbsent(item.type()+":"+item.id()+":"+item.node(),item);
        var rows=unique.values().stream().sorted(Comparator.comparingInt((WorkItem i)->i.priority(time))
            .thenComparing(WorkItem::due,Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(WorkItem::created,Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(WorkItem::id))
            .skip((long)(page-1)*size).limit(size).toList();
        return Result.success(PageResult.build((long)unique.size(),rows));
    }
    private void approvals(Actor a,List<WorkItem> items,boolean expert){
        String table=expert?"expert":"caregiver";
        String query="SELECT s.*,p.user_id FROM "+table+"_schedule_apply s JOIN "+table+" p ON s."+table+"_id=p.id WHERE s.is_deleted=0";
        for(var row:access.db.queryForList(query)){
            boolean mine=number(row,"user_id")==a.id();
            boolean reviewer=expert?a.admin():a.manager()&&!str(row,"community").isBlank()&&Objects.equals(a.community(),row.get("community"));
            if(!mine&&!reviewer) continue;
            String status=str(row,"status");boolean pending="PENDING".equalsIgnoreCase(status);
            String label=(expert?"专家排班":"护工申请")+(pending?"待审批":"APPROVED".equalsIgnoreCase(status)?"已通过":"已驳回");
            items.add(of(expert?"EXPERT_APPLY":"LEAVE",row.get("id"),null,str(row,table+"_name"),status,label,time(row,"create_time"),null,false,
                str(row,"start_time")+" 至 "+str(row,"end_time")+" · "+str(row,"reason")+" "+str(row,"review_comment"),
                reviewer&&pending,mine,mine,number(row,"reviewer_id")==a.id()));
        }
    }
}
