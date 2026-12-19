package com.example.elderly.care;

import java.time.*;
import java.util.*;
import static com.example.elderly.care.CareAccess.*;

public record WorkItem(String type,String id,Long elderId,String name,String node,String label,
                       LocalDateTime created,LocalDateTime due,boolean urgent,String detail,Set<String> tabs){
    public static WorkItem of(String type,Object id,Long elder,String name,String node,String label,
                              LocalDateTime created,LocalDateTime due,boolean urgent,String detail,
                              boolean todo,boolean mine,boolean related,boolean done){
        Set<String> tabs=new LinkedHashSet<>();
        if(todo)tabs.add("todo");
        if(mine)tabs.add("mine");
        if(related)tabs.add("related");
        if(done)tabs.add("done");
        return new WorkItem(type,String.valueOf(id),elder,name,node,label,created,due,urgent,detail,tabs);
    }
    public int priority(LocalDateTime now){
        if(urgent && type.equals("ALERT"))return -1;
        if(urgent)return 0;
        if(due==null)return 3;
        if(!due.isAfter(now))return 1;
        if(soon(now))return 2;
        return 3;
    }
    public boolean soon(LocalDateTime now){
        return due!=null && created!=null && due.isAfter(now) &&
            Duration.between(now,due).toMillis()*5<Duration.between(created,due).toMillis();
    }
    public interface Source {
        void collect(Actor actor,Set<Long> elders,List<WorkItem> items);
    }
}
