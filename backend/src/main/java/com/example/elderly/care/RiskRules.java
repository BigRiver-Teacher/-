package com.example.elderly.care;

import com.example.elderly.common.InspectionResult;
import jakarta.annotation.PostConstruct;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import java.util.*;

@Data
@Component
@ConfigurationProperties(prefix="care.risk")
public class RiskRules {
    private String version="V1.0";
    private List<Integer> weights=List.of(30,25,15,15,5,10);
    private int shortDays=30, longDays=90;
    public static final List<String> KEYS=List.of("fall","gait","health","home","age","care");
    public static final List<String> TITLES=List.of("历史跌倒","步态稳定性","健康状况","居住环境","年龄因素","照护情况");
    static final List<Integer> BASE=List.of(30,25,15,15,5,10);
    @PostConstruct void validate(){
        if(version==null || version.isBlank() || version.length()>64 || shortDays<1 || longDays<1 || weights.size()!=6 ||
           weights.stream().anyMatch(w->w<1 || w>100) || weights.stream().mapToInt(Integer::intValue).sum()!=100)
            throw new IllegalArgumentException("风险规则须配置版本、有效天数和六项合计为100的正数权重");
    }
    static String grade(Integer score){
        if(score==null)return "PENDING";
        if(score<0||score>100)throw new IllegalArgumentException("风险分数越界");
        return score>=85?"EXTREME":score>=70?"HIGH":score>=40?"MEDIUM":"LOW";
    }
    static int rank(String grade){return List.of("PENDING","LOW","MEDIUM","HIGH","EXTREME").indexOf(grade);}
    static String code(String raw){return Objects.toString(raw,"").trim().toUpperCase(Locale.ROOT);}
    static int gait(String raw){return switch(code(raw)){
        case "NORMAL","正常" -> 0;
        case "BORDERLINE","临界","临界状态" -> 10;
        case "ABNORMAL","异常" -> 20;
        case "HIGH","HIGH_RISK","高风险" -> 25;
        default -> -1;
    };}
    static int health(String raw){return switch(code(raw)){
        case "NORMAL","普通","正常" -> 0;
        case "GENERAL","一般","一般异常" -> 5;
        case "IMPORTANT","重要","重要异常" -> 10;
        case "URGENT","紧急","紧急异常" -> 15;
        default -> -1;
    };}
    static int home(String raw){return switch(InspectionResult.parse(raw)){
        case PASS -> 0; case NEED_FIX -> 10; case FAIL -> 15; default -> -1;
    };}
    static int alone(String raw){return switch(code(raw)){
        case "ALONE","LIVING_ALONE","独居" -> 5;
        case "WITH_FAMILY","WITH_CHILD","NURSING_HOME","与子女同住","养老院","非独居","SHARED" -> 0;
        default -> -1;
    };}
    static int age(int age){return age<=0||age>130?-1:age<65?0:age<75?2:age<85?3:5;}
    static int falls(int count,boolean severe){return count>=2||severe?30:count==1?15:-1;}
    static boolean severe(String raw){return Set.of("SEVERE","HEAVY","重度","严重").contains(code(raw));}
    static int verified(String key,String value){return switch(key){
        case "fall" -> switch(code(value)){case "NONE"->0;case "ONCE"->15;case "MULTIPLE","SEVERE"->30;default->-1;};
        case "gait" -> gait(value);
        case "health" -> health(value);
        case "home" -> home(value);
        case "age" -> value!=null&&value.matches("[0-9]{1,3}")?age(Integer.parseInt(value)):-1;
        case "care" -> alone(value);
        default -> -1;
    };}
    public record Factor(String key,String title,int max,Integer points,String reason,String source,String ref,String at){}
    Factor factor(String key,int raw,String reason,String source,String ref,String at){
        int i=KEYS.indexOf(key),max=weights.get(i);
        return new Factor(key,TITLES.get(i),max,raw<0?null:Math.round((float)raw*max/BASE.get(i)),reason,source,ref,at);
    }
    static Integer sum(List<Factor> factors){
        if(factors.size()!=6||factors.stream().anyMatch(f->f.points()==null))return null;
        return factors.stream().mapToInt(Factor::points).sum();
    }
    int validity(String key){return Set.of("gait","health").contains(key)?shortDays:longDays;}
}
