package com.example.elderly.care;

import com.example.elderly.common.Result;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/alert/{id}")
public class AlarmController {
    private final AlarmFlow flow;
    private final DispatchLocation location;
    @GetMapping("/timeline")
    public Result<Map<String,Object>> timeline(@PathVariable long id, HttpServletResponse response){
        response.setHeader("Cache-Control","no-store");
        return Result.success(flow.detail(id));
    }
    @GetMapping("/dispatch-location")
    public Result<DispatchLocation.Position> position(@PathVariable long id, HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        return Result.success(location.read(id));
    }
    @PostMapping("/dispatch-location/start")
    public Result<Void> startLocation(@PathVariable long id,@RequestBody DispatchLocation.Session session) {
        location.start(id,session);return Result.success();
    }
    @PostMapping("/dispatch-location/fix")
    public Result<Void> publishLocation(@PathVariable long id,@RequestBody DispatchLocation.Fix fix) {
        location.publish(id,fix);return Result.success();
    }
    @PostMapping("/dispatch-location/stop")
    public Result<Void> stopLocation(@PathVariable long id,@RequestBody DispatchLocation.Session session) {
        location.stop(id,session);return Result.success();
    }
    @PutMapping("/destination")
    public Result<Void> setDestination(@PathVariable long id,@RequestBody DispatchLocation.Destination destination) {
        location.setDestination(id,destination);return Result.success();
    }
    @PostMapping("/workflow")
    public Result<Void> advance(@PathVariable long id,@RequestBody AlarmFlow.Command action){
        flow.act(id,action);return Result.success();
    }
}
