package com.example.elderly.service.reports;

import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.dto.ReportRequest;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONException;
import com.example.elderly.service.AdminAudit;
import com.example.elderly.service.IScheduleTaskService;
import com.example.elderly.util.LoginUserUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;

@Service
@RequiredArgsConstructor
public class AdminReports {
    private final JdbcTemplate db;
    private final AdminAudit audit;
    private final IScheduleTaskService schedule;
    @Value("${app.reports.font:}") private String font;

    // 字段、表和标题均由服务端指定。客户端只能选择业务和已筛选的主键。
    public record Spec(String title, boolean pdf,String table, String fields,String labels,String scope) {
        String[] columns(){return fields.split(",");}
        String[] headers(){return labels.split(",");}
    }
    private static final String ACTIVE=" AND is_deleted=0";
    private static final Map<String,Spec> SPECS=Map.ofEntries(
        Map.entry("warning",new Spec("跌倒预警",false,"alert",
            "id,elder_name,alert_time,level,location,description,status,handler,handle_time,handle_note",
            "告警编号,老人,告警时间,等级,地点,描述,状态,处理人,处理时间,处理备注",ACTIVE+" AND archived_at IS NULL AND alert_type IN ('FALL','FALL_DETECT','FALL_DELECT')")),
        Map.entry("gait",new Spec("步态历史",false,"gait_record","id,name,date,speed,frequency,step_length,score,result",
            "记录编号,老人,检测时间,步速,步频,步长,评分,结果","")),
        Map.entry("fall",new Spec("既往跌倒记录",false,"fall_record",
            "id,elder_name,fall_time,location,cause,severity,injury_part,treatment,recover_status,recovery_date,handler",
            "记录编号,老人,跌倒时间,地点,原因,程度,受伤部位,治疗,恢复状态,恢复日期,处理人",ACTIVE)),
        Map.entry("health",new Spec("健康备注",false,"health_note",
            "id,elder_name,record_time,recorder,note_type,content,importance,fallow_status","记录编号,老人,记录时间,记录人,类型,内容,重要性,跟踪状态",ACTIVE)),
        Map.entry("expert",new Spec("专家康养咨询报告",true,"expert",
            "id,name,title,specialty,institution,status,rating","专家编号,专家姓名,职称,专长,机构,状态,评分","")),
        Map.entry("caregiver",new Spec("陪护人员名单",false,"caregiver",
            "id,name,gender,age,position,phone,community,status","人员编号,姓名,性别,年龄,职位,联系电话,社区,状态","")),
        Map.entry("push",new Spec("业务推送记录",false,"push_log",
            "id,elder_name,family_phone,channel,scence,content,status,time,retry_count","记录编号,老人,家属电话,渠道,场景,内容,状态,记录时间,重试次数",ACTIVE)),
        Map.entry("community",new Spec("社区处理台账",false,"community_record",
            "id,code,elder_name,alert_type,action,handler,result,review_status,full_time,description,community",
            "记录编号,台账编号,老人,告警类型,措施,处理人,结果,审核状态,处理时间,描述,社区",ACTIVE)),
        Map.entry("space",new Spec("空间风险巡检报表",false,"space",
            "id,code,name,building,floor,occupancy_status,elder_name,safety_rating,risks,last_inspection,last_inspection_result,next_inspection",
            "空间编号,编码,空间名称,楼栋,楼层,入住状态,老人,安全评级,风险,上次巡检,巡检结果,下次巡检","")),
        Map.entry("intervention",new Spec("干预方案列表",false,"intervention",
            "id,code,name,type,leader,priority,status,start_date,end_date,progress,rating","编号,方案编码,名称,类型,负责人,优先级,状态,开始日期,结束日期,进度,评分","")),
        Map.entry("plan",new Spec("干预方案报告",true,"intervention",
            "id,code,name,type,leader,priority,status,start_date,end_date,progress,goals,measures,notes,executed_count,total_count,abnormal_count,avg_exec_rating,rating,actual_start_time,summary,completed_at,termination_reason,terminated_at",
            "编号,方案编码,名称,类型,负责人,优先级,状态,开始日期,结束日期,进度,干预目标,措施,备注,已执行,总次数,异常次数,平均执行评分,总体评分,实际开始,方案总结,完成时间,终止原因,终止时间","")),
        Map.entry("schedule",new Spec("日常康养日程",false,"schedule_task",
            "id,task_code,task_date,task_type,elder_name,priority,task_status,handler,handle_result,complete_time,note",
            "编号,任务编码,执行日期,任务类型,老人,优先级,状态,处理人,处理结果,完成时间,备注",ACTIVE))
    );
    public static Spec spec(String key){
        Spec value=SPECS.get(key);
        if(value==null)throw new BusinessException(400,"不支持该报表");
        return value;
    }

    @Transactional(rollbackFor=Exception.class)
    public void generate(String kind,ReportRequest request,Path target) throws IOException {
        Spec spec=spec(kind);
        boolean admin="admin".equals(db.queryForObject("SELECT role FROM user WHERE id=? AND status='active' AND deleted=0",String.class,LoginUserUtil.getUserId()));
        List<Long> ids=valid(request.ids());
        if("plan".equals(kind) && ids.size()!=1)throw new BusinessException(400,"请选择一份方案");
        int count=0;
        try(ReportWriter writer=spec.pdf()?new PdfReport(spec.title(),font):new ExcelReport(spec.title(),spec.headers())){
            if(kind.equals("expert")){
                var consults=valid(request.consultIds());
                writer.line("专家 "+ids.size()+" 人    咨询 "+consults.size()+" 次");
                Map<String,Long> summary=new TreeMap<>();
                for(int i=0;i<consults.size();i+=400){
                    var part=consults.subList(i,Math.min(i+400,consults.size()));
                    var counts=db.queryForList("SELECT status,COUNT(*) AS amount FROM consult WHERE id IN ("+marks(part.size())+") GROUP BY status",part.toArray());
                    counts.forEach(r->summary.merge(ReportLabels.value("consult", "status", Objects.toString(r.get("status"), "未知")),((Number)r.get("amount")).longValue(),Long::sum));
                }
                if (summary.values().stream().mapToLong(Long::longValue).sum()!=consults.size())
                    throw new BusinessException(409,"部分咨询已变更或不存在，请刷新后重新导出");
                for(var entry:summary.entrySet())writer.line(entry.getKey()+"  "+entry.getValue()+" 次");
                count+=consults.size();
            }
            if(kind.equals("schedule") && ids.isEmpty() && request.schedule()!=null){
                var filter=request.schedule();
                filter.setSize(400L);
                for(long page=1;;page++){
                    filter.setPage(page);
                    var tasks=schedule.taskPage(filter);
                    var part=tasks.getRecords().stream().map(t->t.getId()).toList();
                    if(part.isEmpty())break;
                    count+=writeRows(spec,part,writer,admin);
                    if(page>=tasks.getPages())break;
                }
            }else count+=writeRows(spec,ids,writer,admin);
            if(count==0)throw new BusinessException(400,"当前条件下没有可导出的记录");
            writer.finish(target);
        }catch(IOException ex){
            throw new BusinessException(500,"生成报表失败，请检查临时目录和中文字体配置",ex);
        }
        audit.record("报表导出","EXPORT",spec.title()+" 共 "+count+" 条");
    }

    private List<Long> valid(List<Long> ids){
        if(ids==null)return List.of();
        if(ids.stream().anyMatch(id->id==null || id<=0))throw new BusinessException(400,"记录编号无效");
        return ids.stream().distinct().toList();
    }
    private static String marks(int n){return String.join(",",Collections.nCopies(n,"?"));}

    private int writeRows(Spec spec,List<Long> ids,ReportWriter writer,boolean admin) throws IOException {
        String[] fields=spec.columns(),labels=spec.headers();
        for(int i=0;i<ids.size();i+=400){
            var part=ids.subList(i,Math.min(i+400,ids.size()));
            String projection=spec.fields();
            if (spec.table().equals("gait_record") || spec.table().equals("health_note") || spec.table().equals("alert")) {
                String column=spec.table().equals("gait_record")?"name":"elder_name";
                projection=projection.replace(","+column+",",",COALESCE(NULLIF("+column+",''),"+
                        "(SELECT e.name FROM elder e WHERE e.id="+spec.table()+".elder_id AND e.deleted=0)) AS "+column+",");
            }
            String sql="SELECT "+projection+" FROM "+spec.table()+" WHERE id IN ("+marks(part.size())+")"+spec.scope();
            Map<Long,Map<String,Object>> rows=db.queryForList(sql,part.toArray()).stream()
                .collect(Collectors.toMap(r->((Number)r.get("id")).longValue(),r->r));
            if(rows.size()!=part.size())throw new BusinessException(409,"部分记录已变更或不存在，请刷新后重新导出");
            for(long id:part){
                Object[] values=new Object[fields.length];
                for(int col=0;col<fields.length;col++)values[col]=display(spec.table(),fields[col],rows.get(id).get(fields[col]),admin);
                writer.row(labels,values);
            }
        }
        return ids.size();
    }

    private static final Set<String> PRIVATE=Set.of("summary","termination_reason","content","description","notes","handle_note","injury_part","treatment","cause","note","handle_result","goals","measures","location","action","result","risks","last_inspection_result","score","speed","frequency","step_length","severity","recover_status","recovery_date");
    private static Object display(String table,String field,Object raw,boolean admin){
        if(raw==null)return field.equals("gender")?"未知":"";
        String s=String.valueOf(raw);
        if(field.endsWith("phone"))return s.length()>=8?s.substring(0,3)+"****"+s.substring(s.length()-4):"***";
        if(field.equals("elder_name") || (field.equals("name") && table.equals("gait_record")))
            return s.isBlank()?"":s.substring(0,1)+"**";
        if(!admin && PRIVATE.contains(field))return "已隐藏";
        if(field.equals("id"))return s;
        if(raw instanceof Number)return raw;
        if (field.equals("goals") || field.equals("measures") || field.equals("risks")) {
            s = displayList(s);
        } else {
            s = ReportLabels.value(table, field, s);
        }
        return s.replaceAll("(?<![0-9])(1[0-9]{2})[0-9]{4}([0-9]{4})(?![0-9])","$1****$2");
    }

    private static String displayList(String value) {
        if (!value.stripLeading().startsWith("[")) return value;
        try {
            return JSON.parseArray(value, String.class).stream()
                    .filter(item -> item != null && !item.isBlank())
                    .map(item -> "· " + item.trim())
                    .collect(Collectors.joining("\n"));
        } catch (JSONException ex) {
            return value; // 兼容早期直接保存的文本
        }
    }
}
