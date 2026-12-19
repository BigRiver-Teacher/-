package com.example.elderly.care;

import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.util.LoginUserUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;
import java.sql.Statement;
import java.time.*;
import java.util.*;

@Component
@RequiredArgsConstructor
public class CareAccess {
    final JdbcTemplate db;
    public record Actor(long id,String name,String role,String community) {
        public boolean admin(){return role.equals("admin") || role.equals("staff");}
        public boolean manager(){return admin() || role.equals("supervisor");}
        public boolean family(){return role.equals("elder");}
        public boolean worker(){return role.equals("caregiver");}
        public boolean expert(){return role.equals("expert");}
        public void manage(){allow(manager());}
    }
    public Actor actor(){
        var rows = db.query("SELECT id,real_name,role,community FROM user WHERE id=? AND deleted=0 AND status='active'",
            (r,i)->new Actor(r.getLong(1),r.getString(2),r.getString(3),r.getString(4)),LoginUserUtil.getUserId());
        allow(!rows.isEmpty());
        return rows.get(0);
    }
    public static void allow(boolean ok){if(!ok) throw new BusinessException(403,"无权访问或处理此记录");}
    public static void check(boolean ok,String message){if(!ok) throw new BusinessException(400,message);}
    public static void state(boolean ok){if(!ok) throw new BusinessException(409,"状态已变化，请刷新后重试");}
    static String required(String value,int max){
        check(value!=null && !value.isBlank() && value.length()<=max,"请填写必填项，内容不能超过"+max+"字");
        return value.trim();
    }
    static long number(Map<String,Object> row,String key){return row.get(key) instanceof Number n?n.longValue():Boolean.TRUE.equals(row.get(key))?1:0;}
    static String str(Map<String,Object> row,String key){return Objects.toString(row.get(key),"");}
    static LocalDateTime time(Map<String,Object> row,String key){
        Object v=row.get(key);
        if(v==null) return null;
        return v instanceof java.sql.Timestamp t?t.toLocalDateTime():(LocalDateTime)v;
    }
    static final ZoneId ZONE=ZoneId.of("Asia/Shanghai");
    static LocalDateTime now(){return LocalDateTime.now(ZONE).withNano(0);}
    Map<String,Object> find(String sql,Object... args){
        var rows=db.queryForList(sql,args);
        return rows.isEmpty()?Collections.emptyMap():rows.get(0);
    }
    Map<String,Object> one(String sql,Object... args){
        var row=find(sql,args);
        if(row.isEmpty()) throw new BusinessException(404,"记录不存在");
        return row;
    }
    long insert(String sql,Object... args){
        var keys=new GeneratedKeyHolder();
        db.update(c->{var ps=c.prepareStatement(sql,Statement.RETURN_GENERATED_KEYS);
            for(int i=0;i<args.length;i++) ps.setObject(i+1,args[i]);return ps;},keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }
    // Keep the same scope in paged SQL, object checks and the work center.
    String residentSql(Actor a,List<Object> args){
        if(a.admin())return "SELECT id FROM care_resident";
        if(a.manager()){
            args.add(a.community());
            return "SELECT id FROM care_resident WHERE community=? AND community<>''";
        }
        args.add(a.id());
        return switch(a.role()){
            case "caregiver" -> "SELECT r.elder_id FROM care_active_relation r JOIN care_resident e ON e.id=r.elder_id AND e.community=r.community WHERE r.user_id=?";
            case "expert" -> "SELECT r.elder_id FROM elder_expert r JOIN expert x ON x.id=r.expert_id JOIN elder e ON e.id=r.elder_id AND e.deleted=0 WHERE x.user_id=? AND r.is_deleted=0 AND x.status='ACTIVE'";
            case "elder" -> "SELECT r.elder_id FROM elder_family r JOIN elder e ON e.id=r.elder_id AND e.deleted=0 WHERE r.family_user_id=? AND r.is_deleted=0";
            default -> throw new BusinessException(403,"无效角色");
        };
    }
    public List<Long> ids(Actor a){
        var args=new ArrayList<Object>();
        return db.queryForList(residentSql(a,args),Long.class,args.toArray());
    }
    public void require(Actor a,Long elder){
        var args=new ArrayList<Object>();
        args.add(elder);
        allow(elder!=null && !find("SELECT 1 WHERE ? IN ("+residentSql(a,args)+")",args.toArray()).isEmpty());
    }
    public void requireFamily(long user,long elder){
        allow(!find("SELECT id FROM elder_family WHERE family_user_id=? AND elder_id=? AND is_deleted=0",user,elder).isEmpty());
    }
    public void requireWorker(long user,long elder){
        allow(!find("SELECT id FROM care_active_relation WHERE user_id=? AND elder_id=?",user,elder).isEmpty());
    }
    public void checkHandler(Actor a,Long handler,Long elder){
        if(handler==null || handler==a.id()) return;
        if(a.admin()){
            allow(!find("SELECT id FROM user WHERE id=? AND status='active' AND deleted=0 AND role IN ('caregiver','supervisor','expert','admin','staff')",handler).isEmpty());
            return;
        }
        allow(a.manager() && a.community()!=null && !a.community().isBlank());
        allow(!find("SELECT id FROM user WHERE id=? AND community=? AND role='caregiver' AND deleted=0 AND status='active'",handler,a.community()).isEmpty());
        if(elder!=null)allow(!find("SELECT id FROM care_active_relation WHERE user_id=? AND elder_id=?",handler,elder).isEmpty());
    }
    Map<String,Object> resident(Actor a,long id){require(a,id);return one("SELECT * FROM care_resident WHERE id=?",id);}
    void lock(long elder){one("SELECT id FROM elder WHERE id=? AND deleted=0 FOR UPDATE",elder);}
    Map<String,Object> primary(long elder){return find("SELECT * FROM care_primary WHERE elder_id=?",elder);}
    void audit(Actor a,String action,String note){
        db.update("INSERT INTO operation_log(operate_time,operator,operate_type,module,content,status) VALUES(NOW(),?,?,'智慧照护',?,'SUCCESS')",a.id()+"/"+a.name(),action,note);
    }
}
