package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.elderly.entity.Consult;
import com.example.elderly.entity.Expert;
import com.example.elderly.mapper.ConsultMapper;
import com.example.elderly.mapper.ExpertMapper;
import com.example.elderly.service.ExpertPortalService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class ExpertPortalServiceImpl implements ExpertPortalService {
    private final ExpertMapper expertMapper;
    private final ConsultMapper consultMapper;

    @Override
    public Expert currentExpert(Long userId) {
        return expertMapper.selectOne(new LambdaQueryWrapper<Expert>()
                .eq(Expert::getUserId, userId).last("LIMIT 1"));
    }

    @Override
    public Map<String, Object> workbench(Expert expert) {
        Long expertId = expert.getId();
        Long todayCount = consultMapper.selectCount(new LambdaQueryWrapper<Consult>()
                .eq(Consult::getExpertId, expertId)
                .ge(Consult::getConsultTime, LocalDate.now().atStartOfDay()));
        Long pendingCount = consultMapper.selectCount(new LambdaQueryWrapper<Consult>()
                .eq(Consult::getExpertId, expertId).eq(Consult::getStatus, "pending"));
        Long totalCount = consultMapper.selectCount(
                new LambdaQueryWrapper<Consult>().eq(Consult::getExpertId, expertId));

        Map<String, Object> data = new HashMap<>();
        data.put("expertName", expert.getName());
        data.put("title", expert.getTitle());
        data.put("todayCount", todayCount);
        data.put("pendingCount", pendingCount);
        data.put("totalCount", totalCount);
        data.put("rating", expert.getRating());

        List<Map<String, Object>> trend = new ArrayList<>();
        for (int i = 6; i >= 0; i--) {
            LocalDate day = LocalDate.now().minusDays(i);
            Long count = consultMapper.selectCount(new LambdaQueryWrapper<Consult>()
                    .eq(Consult::getExpertId, expertId)
                    .ge(Consult::getConsultTime, day.atStartOfDay())
                    .lt(Consult::getConsultTime, day.plusDays(1).atStartOfDay()));
            Map<String, Object> point = new HashMap<>();
            point.put("date", day.toString().substring(5));
            point.put("count", count);
            trend.add(point);
        }
        data.put("trend", trend);
        return data;
    }
}
