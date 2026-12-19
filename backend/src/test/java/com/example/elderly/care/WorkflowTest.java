package com.example.elderly.care;

import com.example.elderly.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.example.elderly.care.CareAccess.*;

@ExtendWith(MockitoExtension.class)
class WorkflowTest {
    @Mock CareAccess access;
    @Mock JdbcTemplate db;
    @Mock CareNotices notices;
    private AlarmFlow flow(){return new AlarmFlow(access,db,notices,new CareSettings(),null,null);}
    private static final Actor WORKER=new Actor(3,"甲","caregiver","A");
    private static final Actor MANAGER=new Actor(6,"乙","supervisor","A");
    private void prepare(Actor actor,String node){
        when(access.actor()).thenReturn(actor);
        when(access.one(contains("FROM alert"),eq(9L))).thenReturn(Map.of("id",9L,"owner_user_id",3L,"elder_id",10L,"workflow_node",node,"resolved_by",6L,"response_due",now().plusMinutes(1)));
        if(actor.worker() && actor.id()==3)when(access.primary(10L)).thenReturn(Map.of("user_id",3L));
    }
    private void expect(int code,String action){
        var err=assertThrows(BusinessException.class,()->flow().act(9,new AlarmFlow.Command(action,"测试","MILD",null,null)));
        assertEquals(code,err.getCode());verifyNoInteractions(db,notices);
    }
    @Test void preventsDoubleAccept(){prepare(WORKER,"VERIFY");expect(409,"ACCEPT");}
    @Test void disallowsSelfReview(){prepare(MANAGER,"REVIEW");expect(403,"APPROVE");}
    @Test void noEarlyConfirmation(){prepare(WORKER,"WAIT");expect(409,"FALL");}
    @Test void closedStaysClosed(){prepare(WORKER,"CLOSED");expect(409,"ACCEPT");}
    @Test void cannotExecuteAsFamily(){prepare(new Actor(4,"家属","elder","A"),"WAIT");expect(403,"ACCEPT");}
    @Test void currentOwnerOnly(){prepare(new Actor(8,"另一护工","caregiver","A"),"WAIT");expect(403,"ACCEPT");}
    @Test void urgentBeforeExpiredThenLastFifth(){
        var start=now();var due=start.plusSeconds(180);
        var i=WorkItem.of("VISIT",1,1L,"","","",start,due,false,"",true,false,false,false);
        assertEquals(3,i.priority(start.plusSeconds(144)));
        assertEquals(2,i.priority(start.plusSeconds(145)));
        assertEquals(1,i.priority(due));
        assertTrue(WorkItem.of("ALERT",1,1L,"","","",start,due,true,"",true,false,false,false).priority(start)<i.priority(due));
    }
    @Test void healthExplanation(){
        var o=new VisitService.Observation("良好","正常","正常","独立活动","平稳","已提醒","有","URGENT",null);
        assertThrows(BusinessException.class,()->VisitService.validate(o));
        assertDoesNotThrow(()->VisitService.validate(new VisitService.Observation("良好","正常","正常","独立活动","平稳","已提醒","无","NORMAL",null)));
    }
}
