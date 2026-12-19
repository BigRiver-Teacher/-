package com.example.elderly.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import com.example.elderly.dto.log.OperationLogQueryDTO;
import com.example.elderly.entity.OperationLog;

import java.time.LocalDateTime;
import java.util.List;

public interface IOperationLogService extends IService<OperationLog> {
    IPage<OperationLog> pageList(OperationLogQueryDTO dto);

    List<OperationLog> exportLog(OperationLogQueryDTO dto);

    boolean cleanLog(LocalDateTime beforeDate);
}
