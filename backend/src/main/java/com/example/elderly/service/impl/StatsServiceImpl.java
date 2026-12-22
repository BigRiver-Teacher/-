package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.elderly.entity.Alert;
import com.example.elderly.entity.Elder;
import com.example.elderly.entity.Device;
import com.example.elderly.entity.OperationLog;
import com.example.elderly.entity.User;
import com.example.elderly.mapper.AlertMapper;
import com.example.elderly.mapper.ElderMapper;
import com.example.elderly.mapper.DeviceMapper;
import com.example.elderly.mapper.OperationLogMapper;
import com.example.elderly.mapper.UserMapper;
import com.example.elderly.service.StatsService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class StatsServiceImpl implements StatsService {
    private final UserMapper userMapper;
    private final ElderMapper elderMapper;
    private final OperationLogMapper operationLogMapper;
    private final DeviceMapper deviceMapper;
    private final AlertMapper alertMapper;

    @Override
    public Map<String, Object> overview() {
        Long registeredUsers = userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getDeleted, 0));
        Long reports = operationLogMapper.selectCount(
                new LambdaQueryWrapper<OperationLog>().eq(OperationLog::getModule, "报表导出")
                        .eq(OperationLog::getOperateType, "EXPORT").eq(OperationLog::getStatus, com.example.elderly.common.OperateStatusEnum.SUCCESS));
        Long onlineDevices = deviceMapper.selectCount(
                new LambdaQueryWrapper<Device>().eq(Device::getStatus, "ONLINE"));
        Long pendingWarnings = alertMapper.selectCount(
                new LambdaQueryWrapper<Alert>().isNull(Alert::getArchivedAt).in(Alert::getStatus, "pending", "processing"));
        Map<String, Object> data = new HashMap<>();
        data.put("registeredUsers", registeredUsers);
        data.put("generatedReports", reports);
        data.put("onlineDevices", onlineDevices);
        data.put("totalDevices", deviceMapper.selectCount(new LambdaQueryWrapper<>()));
        data.put("offlineOrFault", deviceMapper.selectCount(new LambdaQueryWrapper<Device>().in(Device::getStatus, "OFFLINE", "FAULT")));
        data.put("totalElders", elderMapper.selectCount(new LambdaQueryWrapper<Elder>().eq(Elder::getDeleted, 0)));
        data.put("pendingWarnings", pendingWarnings);
        return data;
    }
}
