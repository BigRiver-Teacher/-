package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.example.elderly.dto.log.OperationLogQueryDTO;
import com.example.elderly.entity.OperationLog;
import com.example.elderly.mapper.OperationLogMapper;
import com.example.elderly.service.IOperationLogService;
import com.example.elderly.util.DateParseUtil;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class OperationLogServiceImpl extends ServiceImpl<OperationLogMapper, OperationLog>
        implements IOperationLogService {

    @Resource
    private OperationLogMapper operationLogMapper;

    @Override
    public IPage<OperationLog> pageList(OperationLogQueryDTO dto) {
        Page<OperationLog> page = new Page<>(dto.getPage(), dto.getSize());
        LambdaQueryWrapper<OperationLog> wrapper = Wrappers.lambdaQuery(OperationLog.class);
        if (StringUtils.hasText(dto.getType())) {
            wrapper.eq(OperationLog::getOperateType, dto.getType().trim().toUpperCase());
        }
        if (StringUtils.hasText(dto.getModule())) {
            wrapper.eq(OperationLog::getModule, dto.getModule());
        }
        // 操作人：页面是模糊输入，这里必须 like
        if (StringUtils.hasText(dto.getOperator())) {
            wrapper.like(OperationLog::getOperator, dto.getOperator().trim());
        }
        // 执行状态：库里是 SUCCESS/FAILED
        if (StringUtils.hasText(dto.getStatus())) {
            if ("failed".equalsIgnoreCase(dto.getStatus())) wrapper.in(OperationLog::getStatus,"FAIL","FAILED");
            else wrapper.eq(OperationLog::getStatus, dto.getStatus().trim().toUpperCase());
        }
        // 时间区间：此前 pageList 完全没有处理 startDate/endDate，日志页的日期筛选是失效的
        LocalDate startDate = DateParseUtil.parseDate(dto.getStartDate());
        LocalDate endDate = DateParseUtil.parseDate(dto.getEndDate());
        if (startDate != null) {
            wrapper.ge(OperationLog::getOperateTime, startDate.atStartOfDay());
        }
        if (endDate != null) {
            wrapper.lt(OperationLog::getOperateTime, endDate.plusDays(1).atStartOfDay());
        }
        wrapper.orderByDesc(OperationLog::getOperateTime).orderByDesc(OperationLog::getId);
        return baseMapper.selectPage(page, wrapper);
    }

    @Override
    public List<OperationLog> exportLog(OperationLogQueryDTO dto) {
        // 导出同样要能吃 yyyy-MM-dd，否则前端筛选后点导出直接 400
        LocalDateTime start = DateParseUtil.parseDateTime(dto.getStartDate());
        LocalDateTime end = DateParseUtil.parseDateTime(dto.getEndDate());
        if (end != null) {
            // 导出 SQL 用 <= 比较，把结束日期补到当天 23:59:59
            end = end.toLocalDate().atTime(23, 59, 59);
        }
        return operationLogMapper.selectExportList(
                dto.getType() == null ? null : dto.getType().trim().toUpperCase(),
                dto.getModule(), start, end);
    }

    @Override
    public boolean cleanLog(LocalDateTime beforeDate) {
        int count = operationLogMapper.deleteBeforeDate(beforeDate);
        return count >= 0;
    }
}
