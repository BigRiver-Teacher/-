package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.service.notice.ExternalOutbox;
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
@lombok.RequiredArgsConstructor
public class PushLogServiceImpl extends ServiceImpl<PushLogMapper, PushLog> implements PushLogService {
    private final ExternalOutbox outbox;

    @Override
    public IPage<PushLog> pageList(PushLogQueryDTO dto) {
        Page<PushLog> page = new Page<>(dto.getPage(), dto.getSize());
        LambdaQueryWrapper<PushLog> wrapper = new LambdaQueryWrapper<>();
        if(StringUtils.hasText(dto.getChannel())){
            // 库里是 APP/SMS/WECHAT 等大写码，前端传的是小写码，统一归一化
            String code=dto.getChannel().trim().toUpperCase(java.util.Locale.ROOT);
            if (code.equals("PHONE")) wrapper.in(PushLog::getChannel,"PHONE","VOICE");
            else if (code.equals("APP")) wrapper.in(PushLog::getChannel,"APP","PUSH");
            else wrapper.eq(PushLog::getChannel,code);
        }
        if(StringUtils.hasText(dto.getStatus())){
            String code=dto.getStatus().trim().toUpperCase(java.util.Locale.ROOT);
            if (code.equals("FAILED")) wrapper.in(PushLog::getStatus,"FAIL","FAILED");
            else if (code.equals("SENDING")) wrapper.in(PushLog::getStatus,"SENDING","RETRYING");
            else wrapper.eq(PushLog::getStatus,code);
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
        wrapper.orderByDesc(PushLog::getTime).orderByDesc(PushLog::getId);

        var result = baseMapper.selectPage(page, wrapper);
        result.getRecords().forEach(item -> {
            var phone = item.getFamilyPhone();
            if (phone != null && !phone.isBlank())
                item.setFamilyPhone(phone.length() > 7 ? phone.substring(0,3) + "****" + phone.substring(phone.length()-4) : "****");
        });
        return result;
    }

    @Override
    @Transactional
    public String retryPush(Long id) {
        return outbox.retry(id);
    }

    @Override
    @Transactional
    public String batchRetry(PushBatchRetryDTO dto) {
        if(dto.getIds().stream().anyMatch(id->id==null || id<=0)) throw new BusinessException(400,"记录编号无效");
        var results = new java.util.HashSet<String>();
        for (Long id : dto.getIds().stream().distinct().sorted().toList()) results.add(outbox.retry(id));
        return results.size()==1 ? results.iterator().next() : "MIXED";
    }
}
