package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.example.elderly.common.PageResult;
import com.example.elderly.dto.device.DeviceBindDTO;
import com.example.elderly.dto.device.DeviceQueryDTO;
import com.example.elderly.dto.device.DeviceSaveDTO;
import com.example.elderly.dto.device.DeviceUpdateDTO;
import com.example.elderly.entity.Device;
import com.example.elderly.mapper.DeviceMapper;
import com.example.elderly.service.IDeviceService;
import com.example.elderly.vo.DeviceVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import com.example.elderly.common.exception.BusinessException;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class DeviceServiceImpl extends ServiceImpl<DeviceMapper, Device> implements IDeviceService {
    private final com.example.elderly.service.AdminAudit audit;
    private final DeviceMapper deviceMapper;
    private final com.example.elderly.util.DataScopeUtil scope;
    private static final java.util.Map<String,String> TYPE_LABELS=java.util.Map.of(
            "WEARABLE","智能手环","CAMERA","摄像头","LOCATOR","定位器","BUTTON","紧急按钮","GATEWAY","网关","SENSOR","传感器");
    private static String type(String value) {
        if (!StringUtils.hasText(value)) throw new BusinessException(400,"请选择设备类型");
        String code=value.trim().toUpperCase(java.util.Locale.ROOT);
        if (TYPE_LABELS.containsKey(code)) return code;
        return TYPE_LABELS.entrySet().stream().filter(entry->entry.getValue().equals(code)).map(java.util.Map.Entry::getKey)
                .findFirst().orElseThrow(()->new BusinessException(400,"未知设备类型"));
    }
    private static long parseId(String id) {
        try {
            long n=Long.parseLong(id);
            if(n>0) return n;
        } catch(NumberFormatException ignored) { }
        throw new BusinessException(400,"设备或老人编号无效");
    }
    private QueryWrapper<Device> filters(DeviceQueryDTO dto) {
        var conditions=new QueryWrapper<Device>();
        var wrapper = conditions.lambda();
        if(StringUtils.hasText(dto.getDeviceSn())){
            wrapper.like(Device::getDeviceSn,dto.getDeviceSn());
        }
        if(StringUtils.hasText(dto.getDeviceName())){
            wrapper.like(Device::getDeviceName,dto.getDeviceName());
        }
        if(StringUtils.hasText(dto.getStatus())){
            wrapper.eq(Device::getStatus,dto.getStatus());
        }
        if(dto.getBindElderId()!=null){
            wrapper.eq(Device::getBindElderId,dto.getBindElderId());

        }
        if(StringUtils.hasText(dto.getDeviceType())) {
            String code=type(dto.getDeviceType());
            wrapper.in(Device::getDeviceType,code,TYPE_LABELS.get(code));
        }
        if(StringUtils.hasText(dto.getElderName()))wrapper.like(Device::getBindElderName,dto.getElderName().trim());
        return conditions;
    }

    @Override
    public java.util.Map<String,Object> stats(DeviceQueryDTO dto) {
        var aggregate=filters(dto).select("""
            COUNT(*) AS total,
            COUNT(IF(status='ONLINE',1,NULL)) AS online,
            COUNT(IF(status='OFFLINE',1,NULL)) AS offline,
            COUNT(IF(status='FAULT',1,NULL)) AS fault, COALESCE(ROUND(100*COUNT(bind_elder_id)/NULLIF(COUNT(*),0)),0) AS bindRate,
            COUNT(DISTINCT bind_elder_id) AS boundElders
            """);
        return baseMapper.selectMaps(aggregate).get(0);
    }

    @Override
    public PageResult<DeviceVO> listDevice(DeviceQueryDTO dto) {
        Page<Device> page = new Page<>(dto.getPage(), dto.getSize());
        var wrapper=filters(dto).lambda();
        IPage<Device> pageData = deviceMapper.selectPage(page, wrapper.orderByDesc(Device::getCreateTime).orderByDesc(Device::getId));
        List<DeviceVO> voList = pageData.getRecords().stream().map(this::convertVO)
                .collect(Collectors.toList());
        return new PageResult<>(pageData.getTotal(),voList);
    }

    @Override
    @Transactional(rollbackFor=Exception.class)
    public void addDevice(DeviceSaveDTO dto) {
        if(!StringUtils.hasText(dto.getDeviceSn()) || !StringUtils.hasText(dto.getDeviceName()))
            throw new BusinessException(400,"请填写设备编号和名称");
        Device device = new Device();
        device.setDeviceSn(dto.getDeviceSn());
        device.setDeviceName(dto.getDeviceName());
        device.setDeviceType(type(dto.getDeviceType()));
        device.setLocation(dto.getLocation());
        device.setInstallDate(dto.getInstallDate());
        device.setAlertRule(dto.getAlertRule());
        device.setStatus("PENDING");
        if(deviceMapper.insert(device)!=1) throw new BusinessException(409,"设备写入失败");
        audit.record("设备","INSERT","设备 #"+device.getId());
    }

    @Override
    @Transactional(rollbackFor=Exception.class)
    public void updateDevice(Long id,DeviceUpdateDTO dto) {
        if(!StringUtils.hasText(dto.getDeviceName())) throw new BusinessException(400,"请填写设备名称");
        if(!update(new LambdaUpdateWrapper<Device>().eq(Device::getId,id)
                .set(Device::getDeviceName,dto.getDeviceName().trim()).set(Device::getDeviceType,type(dto.getDeviceType()))
                .set(dto.getLocation()!=null,Device::getLocation,dto.getLocation())
                .set(dto.getAlertRule()!=null,Device::getAlertRule,dto.getAlertRule())))
            throw new BusinessException(404,"设备不存在");
        audit.record("设备","UPDATE","设备 #"+id);
    }

    @Override
    @Transactional(rollbackFor=Exception.class)
    public void deleteDevice(Long id) {
        if(!removeById(id))throw new BusinessException(404,"设备不存在");
        audit.record("设备","DELETE","设备 #"+id);
    }

    @Override
    @Transactional(rollbackFor=Exception.class)
    public void bindElder(DeviceBindDTO dto) {
        Device device = getById(parseId(dto.getDeviceId()));
        if(device==null){
            throw new BusinessException(404,"设备不存在");
        }
        long elderId=parseId(dto.getElderId());
        String name=scope.requireElderName(elderId);
        if(!update(new LambdaUpdateWrapper<Device>().eq(Device::getId,device.getId()).isNull(Device::getBindElderId)
                .setSql("binding_version=binding_version+1").set(Device::getBindElderId,elderId).set(Device::getBindElderName,name).set(Device::getBindTime,LocalDateTime.now())))
            throw new BusinessException(409,"设备已绑定，请刷新");
        audit.record("设备","BIND","设备 #"+device.getId()+" 关联档案 #"+elderId);
    }

    @Override
    @Transactional(rollbackFor=Exception.class)
    public void unbindElder(Long deviceId) {
        Device device = getById(deviceId);
        if(device==null){
            throw new BusinessException(404,"设备不存在");
        }
        if(!update(new LambdaUpdateWrapper<Device>().eq(Device::getId,deviceId).isNotNull(Device::getBindElderId)
                .setSql("binding_version=binding_version+1").set(Device::getBindElderId,null).set(Device::getBindElderName,null).set(Device::getBindTime,null)))
            throw new BusinessException(409,"设备绑定已变化，请刷新");
        audit.record("设备","UNBIND","设备 #"+deviceId);
    }

    @Override
    public DeviceVO getDeviceDetail(Long id) {
        Device device = getById(id);
        return convertVO(device);
    }
    private DeviceVO convertVO(Device entity){
        DeviceVO vo = new DeviceVO();
        vo.setId(entity.getId());
        vo.setDeviceSn(entity.getDeviceSn());
        vo.setDeviceName(entity.getDeviceName());
        String code=entity.getDeviceType();
        if (StringUtils.hasText(code) && (TYPE_LABELS.containsKey(code.toUpperCase(java.util.Locale.ROOT)) || TYPE_LABELS.containsValue(code))) code=type(code);
        vo.setDeviceType(code);
        vo.setStatus(entity.getStatus()==null?null:entity.getStatus().toUpperCase(java.util.Locale.ROOT));
        vo.setBattery(entity.getBattery());
        vo.setFirmware(entity.getFirmware());
        vo.setBindElder(entity.getBindElderName());
        vo.setBindElderId(entity.getBindElderId());
        vo.setBindTime(entity.getBindTime());
        vo.setLastOnline(entity.getLastOnlineTime());
        vo.setLocation(entity.getLocation());
        vo.setInstallDate(entity.getInstallDate());
        vo.setAlertRule(entity.getAlertRule());
        return vo;
    }

}
