package com.example.elderly.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.example.elderly.annotation.RequireRole;
import com.example.elderly.common.PageResult;
import com.example.elderly.common.AlertLevelEnum;
import com.example.elderly.common.Result;
import com.example.elderly.dto.alert.AlertBatchDTO;
import com.example.elderly.dto.alert.AlertProcessDTO;
import com.example.elderly.dto.alert.AlertQueryDTO;
import com.example.elderly.dto.alert.AlertCreateDTO;
import com.example.elderly.entity.Alert;
import com.example.elderly.vo.AlertVO;
import java.util.stream.Collectors;
import com.example.elderly.service.AlertService;
import lombok.RequiredArgsConstructor;
import jakarta.validation.Valid;
import org.springframework.validation.annotation.Validated;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

@Tag(name = "告警管理")
@RestController
@RequestMapping("/api/alert")
@RequiredArgsConstructor
// 管理端告警页 + 陪护/主管端「告警处置」共用；具体写操作仍有数据范围校验
@RequireRole({"admin", "staff", "caregiver", "supervisor"})
public class AlertController {
    private final AlertService alertService;

    /**
     * 创建告警：供视频检测等能力把识别结果写入业务告警列表。
     * 返回新告警的 ID。
     */
    @PostMapping("/create")
    @RequireRole({"admin", "staff"})
    public Result<Object> create(@Valid @RequestBody AlertCreateDTO dto) {
        Long id = alertService.createAlert(dto);
        return Result.success(id > 9007199254740991L ? id.toString() : id);
    }

    @GetMapping("/list")    public Result<PageResult<AlertVO>> list(@Valid AlertQueryDTO dto){
        IPage<Alert> page = alertService.pageList(dto);
        PageResult<AlertVO> result = PageResult.build(page.getTotal(),
                page.getRecords().stream().map(AlertController::toVO).collect(Collectors.toList()));
        return Result.success(result);
    }

    private static AlertVO toVO(Alert a) {
        AlertVO vo = new AlertVO();
        vo.setId(a.getId());
        vo.setElderlyName(a.getElderName());
        vo.setElderlyId(a.getElderId());
        vo.setWarningType(a.getAlertType());
        vo.setPriority(AlertLevelEnum.getByCode(a.getLevel()).map(AlertLevelEnum::getCode).orElse("unknown"));
        vo.setDescription(a.getDescription());
        vo.setTime(a.getAlertTime());
        vo.setLocation(a.getLocation());
        vo.setStatus(a.getStatus() == null ? null : a.getStatus().toLowerCase());
        vo.setHandler(a.getHandler());
        vo.setRead(Integer.valueOf(1).equals(a.getRead()));
        vo.setHandleNote(a.getHandleNote());
        vo.setHandleTime(a.getHandleTime());
        vo.setContactPhone(a.getContactPhone());
        vo.setEmergencyContact(a.getEmergencyContact());
        vo.setSuggestedAction(a.getSuggestedAction());
        vo.setDetectionTaskId(a.getDetectionTaskId());
        vo.setEventId(a.getEventId());
        vo.setConfidence(a.getConfidence());
        vo.setModelVersion(a.getModelVersion());
        vo.setVideoId(a.getVideoId());
        vo.setStartFrame(a.getStartFrame());
        vo.setEndFrame(a.getEndFrame());
        vo.setWorkflowNode(a.getWorkflowNode());
        vo.setBusinessSource(a.getBusinessSource());
        vo.setArchivedAt(a.getArchivedAt());
        vo.setArchivedBy(a.getArchivedBy());
        vo.setArchiveReason(a.getArchiveReason());
        return vo;
    }
    public record ArchiveRequest(String reason) {}

    @PutMapping("/archive/{id}")
    @RequireRole({"admin"})
    public Result<Void> archive(@PathVariable Long id, @RequestBody ArchiveRequest request) {
        alertService.archive(id, request.reason());
        return Result.success();
    }

    @PutMapping("/process/{id}")
    public Result<String> process(@PathVariable Long id,
                                  @Validated @RequestBody AlertProcessDTO dto){
        boolean ok = alertService.processAlert(id, dto);
        return ok?Result.success("处理成功"):Result.fail(400,"警告不存在");
    }
    @PutMapping("/ignore/{id}")
    public Result<String> ignore(@PathVariable Long id){
        boolean ok = alertService.ignoreAlert(id);
        return ok?Result.success("忽略成功"):Result.fail(400,"警告不存在");

    }
    @PutMapping("/read/{id}")
    public Result<String> read(@PathVariable Long id){
        boolean ok = alertService.readAlert(id);
        return ok?Result.success():Result.fail(400,"警告不存在");
    }
    @PutMapping("/batch-read")
    @RequireRole({"admin", "staff"})
    public Result<Void> batchRead(@Validated @RequestBody AlertBatchDTO dto) {
        alertService.batchRead(dto);
        return Result.success();
    }
    @PutMapping("/batch-process")
    @RequireRole({"admin", "staff"})
    public Result<String> batchProcess(@Validated @RequestBody AlertBatchDTO dto){
        alertService.batchProcess(dto);
        return Result.success("批量处理成功");
    }
    @PutMapping("/batch-ignore")
    @RequireRole({"admin", "staff"})
    public Result<String> batchIgnore(@Validated @RequestBody AlertBatchDTO dto){
        alertService.batchIgnore(dto);
        return Result.success("批量忽略成功");
    }
}
