package com.example.elderly.care;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.example.elderly.care.RiskRules.*;

class RiskRulesTest {
    @ParameterizedTest @CsvSource({"0,LOW","39,LOW","40,MEDIUM","69,MEDIUM","70,HIGH","84,HIGH","85,EXTREME","100,EXTREME"})
    void boundaries(int score,String expected){assertEquals(expected,grade(score));}
    @Test void doNotScoreIncomplete(){
        RiskRules r=new RiskRules();
        var factors=KEYS.stream().map(k->r.factor(k,BASE.get(KEYS.indexOf(k)),"","","","")).toList();
        assertEquals(100,sum(factors));
        assertNull(sum(factors.subList(0,5)));
        var incomplete=new ArrayList<>(factors);
        incomplete.set(0,r.factor("fall",falls(0,false),"","","",""));
        assertEquals("PENDING",grade(sum(incomplete)));
        assertEquals(0,verified("fall","NONE"));
    }
    @Test void normalize(){
        assertEquals(10,gait("临界"));assertEquals(10,gait("borderline"));assertEquals(25,gait("high_risk"));
        assertEquals(-1,gait("未知"));assertEquals(-1,alone("常住"));assertEquals(5,alone("独居"));assertEquals(0,alone("WITH_CHILD"));
        assertEquals(5,health("一般异常"));assertEquals(15,health("urgent"));assertEquals(10,home("需整改"));assertEquals(-1,home("A"));
        assertEquals(30,falls(1,severe("重度")));assertEquals(30,falls(2,false));assertEquals(15,falls(1,false));
        assertEquals(0,age(64));assertEquals(2,age(65));assertEquals(3,age(75));assertEquals(5,age(85));assertEquals(-1,age(0));
    }
    @Test void weights(){
        var r=new RiskRules();r.setWeights(List.of(20,35,15,15,5,10));r.validate();
        assertEquals(10,r.factor("fall",15,"","","","").points());
        r.setWeights(List.of(5,5));assertThrows(IllegalArgumentException.class,r::validate);
    }
}
