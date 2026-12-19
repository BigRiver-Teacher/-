package com.example.elderly.care;

import com.example.elderly.common.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/alert/{id}")
public class AlarmController {
    private final AlarmFlow flow;
    @GetMapping("/timeline")
    public Result<Map<String,Object>> timeline(@PathVariable long id){return Result.success(flow.detail(id));}
    @PostMapping("/workflow")
    public Result<Void> advance(@PathVariable long id,@RequestBody AlarmFlow.Command action){
        flow.act(id,action);return Result.success();
    }
}
