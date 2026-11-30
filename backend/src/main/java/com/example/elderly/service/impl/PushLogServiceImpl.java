package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.example.elderly.common.PushStatusEnum;
import com.example.elderly.dto.push.PushBatchRetryDTO;
import com.example.elderly.dto.push.PushLogQueryDTO;
import com.example.elderly.entity.PushLog;
import com.example.elderly.mapper.PushLogMapper;
import com.example.elderly.service.PushLogService;
import com.example.elderly.util.DateParseUtil;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;

@Service
public class PushLogServiceImpl extends ServiceImpl<PushLogMapper, PushLog> implements PushLogService {
    @Override
    public IPage<PushLog> pageList(PushLogQueryDTO dto) {
        Page<PushLog> page = new Page<>(dto.getPage(), dto.getSize());
        LambdaQueryWrapper<PushLog> wrapper = new LambdaQueryWrapper<>();
        if(StringUtils.hasText(dto.getChannel())){
            // 库里是 APP/SMS/WECHAT 等大写码，前端传的是小写码，统一归一化
            wrapper.eq(PushLog::getChannel,dto.getChannel().trim().toUpperCase());
        }
        if(StringUtils.hasText(dto.getStatus())){
            wrapper.eq(PushLog::getStatus,dto.getStatus().trim().toUpperCase());
        }
        if(StringUtils.hasText(dto.getElderName())){
            wrapper.like(PushLog::getElderName,dto.getElderName().trim());
        }
        // 时间区间：此前页面只在本地过滤已加载的 1000 条，翻页/超量就会漏
        LocalDate startDate = DateParseUtil.parseDate(dto.getStartDate());
        LocalDate endDate = DateParseUtil.parseDate(dto.getEndDate());
        if (startDate != null) {
            wrapper.ge(PushLog::getTime, startDate.atStartOfDay());
        }
        if (endDate != null) {
            wrapper.lt(PushLog::getTime, endDate.plusDays(1).atStartOfDay());
        }
        wrapper.orderByDesc(PushLog::getTime);

        return baseMapper.selectPage(page, wrapper);
    }

    @Override
    @Transactional
    public boolean retryPush(Long id) {
        PushLog log=getById(id);
        if(log==null){
            return false;
        }
        log.setStatus(PushStatusEnum.SENDING.getCode());
        log.setRetryCount(log.getRetryCount()+1);
        return updateById(log);
    }

    @Override
    @Transactional
    public boolean batchRetry(PushBatchRetryDTO dto) {
        for (Long lid : dto.getIds()) {
            retryPush(lid);
        }
        return true;
    }
}
