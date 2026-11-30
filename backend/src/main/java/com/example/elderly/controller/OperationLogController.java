package com.example.elderly.controller;

import lombok.RequiredArgsConstructor;
import com.example.elderly.annotation.RequireRole;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.example.elderly.common.PageResult;
import com.example.elderly.common.Result;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.dto.log.OperationLogQueryDTO;
import com.example.elderly.entity.OperationLog;
import com.example.elderly.service.IOperationLogService;
import com.example.elderly.util.DateParseUtil;
import jakarta.servlet.http.HttpServletResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

@Tag(name = "操作日志")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/log")
@RequireRole({"admin", "staff"})
public class OperationLogController {
    private final IOperationLogService operationLogService;

    @GetMapping("/list")
    public Result<PageResult<OperationLog>> list(OperationLogQueryDTO dto) {
        IPage<OperationLog> page = operationLogService.pageList(dto);
        return Result.success(PageResult.build(page));
    }

    @GetMapping("/export")
    public Result<List<OperationLog>> export(OperationLogQueryDTO dto, HttpServletResponse response) {
        List<OperationLog> list = operationLogService.exportLog(dto);
        return Result.success(list);
    }


    @DeleteMapping("/clean")
    public Result<String> clean(@RequestParam String beforeDate) {
        // 前端传的是 yyyy-MM-dd，原来要求完整 ISO 时间串，直接 400；统一走宽松解析
        LocalDateTime date = DateParseUtil.parseDateTime(beforeDate);
        if (date == null) {
            throw new BusinessException(400, "beforeDate 不能为空");
        }
        boolean flag = operationLogService.cleanLog(date);
        if (!flag) {
            throw new BusinessException(500, "清理失败");
        }
        return Result.success("清理成功");
    }
}
