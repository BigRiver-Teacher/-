package com.example.elderly.controller;

import lombok.RequiredArgsConstructor;
import com.example.elderly.annotation.RequireRole;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;
import java.util.List;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.example.elderly.common.PageResult;
import com.example.elderly.common.Result;
import com.example.elderly.dto.community.CommunityQueryDTO;
import com.example.elderly.dto.community.CommunityReviewDTO;
import com.example.elderly.dto.community.CommunitySaveDTO;
import com.example.elderly.entity.CommunityRecord;
import com.example.elderly.service.CommunityRecordService;
import org.springframework.validation.annotation.Validated;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

@Tag(name = "社区联动")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/community")
@RequireRole({"admin", "staff"})
public class CommunityRecordController {
    private final CommunityRecordService communityRecordService;
    @GetMapping("/list")
    public Result<PageResult<CommunityRecord>> list(@Validated CommunityQueryDTO dto){
        return Result.success(PageResult.build(communityRecordService.pageList(dto)));
    }
    @PostMapping(consumes="application/json")
    public Result<String> add(@Validated @RequestBody CommunitySaveDTO dto){
        Long id = communityRecordService.add(dto, List.of());
        return Result.success("添加成功,ID:"+id);
    }
    @PutMapping(value="/{id}", consumes="application/json")
    public Result<String> edit(@PathVariable Long id,@Validated @RequestBody CommunitySaveDTO dto){
        boolean ok=communityRecordService.edit(id, dto, List.of());
        return ok? Result.success("编辑成功"):Result.fail(400,"台账记录不存在");
    }
    @PostMapping(consumes="multipart/form-data")
    public Result<String> addWithFiles(@Validated @RequestPart("record") CommunitySaveDTO dto,
            @RequestPart(value="files", required=false) List<MultipartFile> files) {
        return Result.success(String.valueOf(communityRecordService.add(dto, files)));
    }

    @PutMapping(value="/{id}", consumes="multipart/form-data")
    public Result<Void> editWithFiles(@PathVariable Long id, @Validated @RequestPart("record") CommunitySaveDTO dto,
            @RequestPart(value="files", required=false) List<MultipartFile> files) {
        return communityRecordService.edit(id, dto, files) ? Result.success() : Result.fail(404, "台账记录不存在");
    }

    @GetMapping("/{id}/attachments/{key}")
    public ResponseEntity<byte[]> download(@PathVariable Long id, @PathVariable String key) {
        return communityRecordService.download(id, key);
    }

    @DeleteMapping("/{id}")
    @RequireRole("admin")
    public Result<String> delete(@PathVariable Long id){
        boolean ok=communityRecordService.deleteRecord(id);
        return ok?Result.success("删除成功"):Result.fail(400,"台账记录不存在");
    }
    @PutMapping("/review/{id}")
    public Result<String> review(@PathVariable Long id,@Validated @RequestBody CommunityReviewDTO dto){
        boolean ok=communityRecordService.review(id,dto);
        return ok?Result.success("审核成功"):Result.fail(400,"台账记录不存在");
    }
}
