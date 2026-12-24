package com.example.elderly.controller;

import com.example.elderly.annotation.RequireRole;
import com.example.elderly.common.Result;
import com.example.elderly.dto.intervention.*;
import com.example.elderly.entity.Intervention;
import com.example.elderly.entity.InterventionRecord;
import com.example.elderly.service.InterventionRecordService;
import com.example.elderly.service.InterventionService;
import com.example.elderly.vo.PageVO;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;
import java.util.List;

@Tag(name = "干预方案")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/intervention")
// 方案的增删改审仅管理端；专家端只读「干预方案建议」由方法级放行
@RequireRole({"admin", "staff"})
public class InterventionController {
    private final InterventionService interventionService;
    private final InterventionRecordService recordService;

    @GetMapping("/list")
    @RequireRole({"admin", "staff", "expert"})
    public Result<PageVO<Intervention>> list(InterventionQueryDTO dto) {
        return Result.success(interventionService.pageList(dto));
    }

    @PostMapping
    // 专家端可自主创建干预方案建议（其余写操作仍限管理端）
    @RequireRole({"admin", "staff", "expert"})
    public Result<Intervention> add(@RequestBody @Validated InterventionSaveDTO dto) {
        return Result.success(interventionService.addIntervention(dto));
    }

    @PutMapping("/{id}")
    public Result<Intervention> edit(@PathVariable Long id, @RequestBody @Validated InterventionSaveDTO dto) {
        return Result.success(interventionService.updateIntervention(id, dto));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        interventionService.deleteIntervention(id);
        return Result.success();
    }

    @PutMapping("/review/{id}")
    public Result<Void> audit(@PathVariable Long id, @RequestBody @Validated InterventionAuditDTO dto) {
        interventionService.auditIntervention(id, dto);
        return Result.success();
    }

    @PutMapping("/submit/{id}")
    public Result<Void> submit(@PathVariable Long id) {
        interventionService.submitIntervention(id);
        return Result.success();
    }

    @PutMapping("/start/{id}")
    public Result<Void> start(@PathVariable Long id) {
        interventionService.startIntervention(id);
        return Result.success();
    }

    @PutMapping("/resume/{id}")
    public Result<Void> resume(@PathVariable Long id) {
        interventionService.resumeIntervention(id);
        return Result.success();
    }

    @PutMapping("/pause/{id}")
    public Result<Void> pause(@PathVariable Long id) {
        interventionService.pauseIntervention(id);
        return Result.success();
    }

    @PutMapping("/terminate/{id}")
    public Result<Void> terminate(@PathVariable Long id, @RequestBody @Validated InterventionTerminateDTO dto) {
        interventionService.terminateIntervention(id, dto.reason());
        return Result.success();
    }

    @PutMapping("/complete/{id}")
    public Result<Void> complete(@PathVariable Long id, @RequestBody @Validated InterventionCompleteDTO dto) {
        interventionService.completeIntervention(id, dto);
        return Result.success();
    }

    @PostMapping(value = "/record", consumes = "application/json")
    public Result<String> addRecord(@Validated @RequestBody InterventionRecordSaveDTO dto) {
        return Result.success(String.valueOf(recordService.saveRecord(null, dto, List.of())));
    }

    @PostMapping(value = "/record", consumes = "multipart/form-data")
    public Result<String> addRecordWithFiles(@Validated @RequestPart("record") InterventionRecordSaveDTO dto,
            @RequestPart(value = "files", required = false) List<MultipartFile> files) {
        return Result.success(String.valueOf(recordService.saveRecord(null, dto, files)));
    }

    @PutMapping(value = "/record/{id}", consumes = "application/json")
    public Result<String> editRecord(@PathVariable Long id, @Validated @RequestBody InterventionRecordSaveDTO dto) {
        return Result.success(String.valueOf(recordService.saveRecord(id, dto, List.of())));
    }

    @PutMapping(value = "/record/{id}", consumes = "multipart/form-data")
    public Result<String> editRecordWithFiles(@PathVariable Long id, @Validated @RequestPart("record") InterventionRecordSaveDTO dto,
            @RequestPart(value = "files", required = false) List<MultipartFile> files) {
        return Result.success(String.valueOf(recordService.saveRecord(id, dto, files)));
    }

    @GetMapping("/record/{id}/attachments/{key}")
    public ResponseEntity<byte[]> download(@PathVariable Long id, @PathVariable String key) {
        return recordService.download(id, key);
    }

    @GetMapping("/{id}")
    @RequireRole({"admin", "staff", "expert"})
    public Result<Intervention> detail(@PathVariable Long id) {
        Intervention intervention = interventionService.getDetailById(id);
        return Result.success(intervention);
    }

    @GetMapping("/records/{id}")
    @RequireRole({"admin", "staff", "expert"})
    public Result<PageVO<InterventionRecord>> recordList(
            @PathVariable Long id,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "10") Integer size
    ) {
        PageVO<InterventionRecord> pageData = recordService.listByInterventionId(id, page, size);
        return Result.success(pageData);
    }
}
