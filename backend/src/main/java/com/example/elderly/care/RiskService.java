package com.example.elderly.care;

import com.alibaba.fastjson2.JSON;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.time.*;
import java.util.*;
import static com.example.elderly.care.CareAccess.*;
import static com.example.elderly.care.RiskRules.*;

@Service
@RequiredArgsConstructor
public class RiskService {
    private final CareAccess access;
    private final RiskRules rules;
    private final RiskEvidence evidence;
    private final JdbcTemplate db;
    private final CareNotices notices;

    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public long refresh(long elder){
        access.lock(elder);
        return assess(elder);
    }
    private long assess(long elder){
        var factors=evidence.load(elder);
        Integer score=sum(factors);String grade=grade(score);
        var old=access.find("SELECT * FROM risk_assessment WHERE elder_id=? AND is_deleted=0 ORDER BY id DESC LIMIT 1",elder);
        long id=number(old,"id");
        String json=JSON.toJSONString(factors,com.alibaba.fastjson2.JSONWriter.Feature.WriteNulls);
        boolean changed=old.isEmpty() || !rules.getVersion().equals(old.get("version")) ||
            !JSON.parseArray(json).equals(JSON.parseArray(str(old,"basis")));
        if(changed){
            id=access.insert("INSERT INTO risk_assessment(elder_id,score,grade,basis,version) VALUES(?,?,?,?,?)",elder,score,grade,json,rules.getVersion());
        }
        var review=access.find("SELECT * FROM risk_review WHERE elder_id=? AND kind='REVIEW' AND is_deleted=0 ORDER BY id DESC LIMIT 1",elder);
        boolean due=review.get("next_date")!=null && !LocalDate.parse(str(review,"next_date")).isAfter(now().toLocalDate());
        int previous=rank(str(old,"grade"));
        boolean rise=changed && rank(grade)>previous && (previous>=1 || rank(grade)>=3);
        if(!review.isEmpty() && review.get("reviewed_at")==null){
            if(changed)db.update("UPDATE risk_review SET assessment_id=? WHERE id=? AND reviewed_at IS NULL",id,review.get("id"));
        }else if(due || rise || (rank(grade)>=3 && review.isEmpty())){
            long reviewId=access.insert("INSERT INTO risk_review(elder_id,assessment_id,kind) VALUES(?,?,'REVIEW')",elder,id);
            notices.managers(elder,"risk:"+reviewId,due?"风险复核已到期":grade.equals("EXTREME")?"极高风险，请优先复核":"风险评估待复核","/care/risk?id="+elder,false);
        }
        return id;
    }
    public record Note(long assessmentId,String opinion,String measures,LocalDate nextDate,Map<String,String> data){}
    @Transactional
    public void comment(long elder,String kind,Note note){
        var a=access.actor();
        if("ADVICE".equals(kind))allow(a.expert());else a.manage();
        access.lock(elder);access.require(a,elder);
        var latest=access.one("SELECT id,basis FROM risk_assessment WHERE elder_id=? AND is_deleted=0 ORDER BY id DESC LIMIT 1",elder);
        state(note.assessmentId()==number(latest,"id"));
        String opinion=required(note.opinion(),1000);
        if("REVIEW".equals(kind)){
            check(note.nextDate()!=null&&note.nextDate().isAfter(now().toLocalDate()),"下次评估须选择今天之后的日期");
            state(db.update("""
                UPDATE risk_review SET reviewer_id=?,opinion=?,measures=?,next_date=?,reviewed_at=NOW()
                WHERE open_elder=? AND assessment_id=? AND reviewed_at IS NULL
                """,a.id(),opinion,required(note.measures(),1000),note.nextDate(),elder,note.assessmentId())==1);
        }else{
            boolean verify=kind.equals("VERIFY");
            check(verify||kind.equals("ADVICE"),"未知操作");
            if(verify){
                check(note.data()!=null&&!note.data().isEmpty(),"请补充核验资料");
                var missing=new HashSet<String>();
                for(var f:evidence.load(elder))if(f.points()==null)missing.add(f.key());
                note.data().forEach((key,value)->check(missing.contains(key) && verified(key,value)>=0,"只能补充缺失资料，请核对取值并刷新"));
            }
            db.update("""
                INSERT INTO risk_review(elder_id,assessment_id,kind,reviewer_id,opinion,verified_data,reviewed_at)
                VALUES(?,?,?,?,?,?,NOW())
                """,elder,note.assessmentId(),kind,a.id(),opinion,verify?JSON.toJSONString(note.data()):null);
            if(verify)assess(elder);
        }
        access.audit(a,switch(kind){case "VERIFY"->"核验评估资料";case "REVIEW"->"复核风险";default->"专家建议";},"老人 #"+elder+" 评估 #"+note.assessmentId());
    }
}
