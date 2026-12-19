package com.example.elderly.controller;

import com.example.elderly.common.Result;
import com.example.elderly.dto.space.SpaceInspectionSaveDTO;
import com.example.elderly.dto.space.SpaceQueryDTO;
import com.example.elderly.dto.space.SpaceSaveDTO;
import com.example.elderly.entity.Space;
import com.example.elderly.entity.SpaceInspection;
import com.example.elderly.service.SpaceInspectionService;
import com.example.elderly.service.SpaceService;
import com.example.elderly.vo.PageVO;
import com.example.elderly.vo.SpaceDetailVO;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import com.example.elderly.annotation.RequireRole;
import com.example.elderly.service.InspectionFiles;
import org.springframework.web.multipart.MultipartFile;

@Tag(name = "适老化空间")
@RestController
@RequestMapping("/api/space")
@RequiredArgsConstructor
@RequireRole({"admin","staff","supervisor","caregiver"})
public class SpaceController {
    private final InspectionFiles files;
    private final SpaceService spaceService;
    private final SpaceInspectionService inspectionService;

    @GetMapping("/list")
    public Result<PageVO<Space>> list(SpaceQueryDTO dto) {
        PageVO<Space> page = spaceService.pageList(dto);
        return Result.success(page);
    }

    @RequireRole({"admin","staff"})
    @PostMapping
    public Result<Void> add(@RequestBody @Validated SpaceSaveDTO dto) {
        spaceService.saveOrUpdateSpace(dto);
        return Result.success();
    }

    @RequireRole({"admin","staff"})
    @PutMapping("/{id}")
    public Result<Void> edit(@PathVariable Long id, @RequestBody @Validated SpaceSaveDTO dto) {
        dto.setId(id);
        spaceService.saveOrUpdateSpace(dto);
        return Result.success();
    }

    @RequireRole({"admin","staff"})
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        spaceService.deleteSpace(id);
        return Result.success();
    }

    @GetMapping("/{id}")
    public Result<SpaceDetailVO> detail(@PathVariable Long id) {
        Space space = spaceService.getDetailById(id);
        List<SpaceInspection> records = inspectionService.listBySpaceId(id);
        SpaceDetailVO vo = new SpaceDetailVO();
        vo.setSpace(space);
        vo.setInspectionHistory(records);
        return Result.success(vo);
    }

    @PostMapping(value="/inspection", consumes="application/json")
    public Result<Space> addInspect(@RequestBody @Validated SpaceInspectionSaveDTO dto) {
        return Result.success(inspectionService.addInspection(dto,null,null));
    }

    @PostMapping(value="/inspection", consumes="multipart/form-data")
    public Result<Space> inspect(@Validated @RequestPart("record") SpaceInspectionSaveDTO record,
            @RequestPart(value="before",required=false) List<MultipartFile> before,
            @RequestPart(value="after",required=false) List<MultipartFile> after) {
        return Result.success(inspectionService.addInspection(record,before,after));
    }

    @GetMapping("/inspection/files/{id}")
    public org.springframework.http.ResponseEntity<byte[]> download(@PathVariable long id) {
        return files.download(id);
    }

    @PostMapping("/inspection/{id}/files")
    public Result<Void> append(@PathVariable long id, @RequestParam String phase, @RequestPart("files") List<MultipartFile> uploads) {
        files.add(id,phase,uploads);
        return Result.success();
    }
}
