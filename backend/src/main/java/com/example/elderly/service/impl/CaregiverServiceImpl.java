package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.example.elderly.dto.caregiver.CaregiverQueryDTO;
import com.example.elderly.dto.caregiver.CaregiverSaveDTO;
import com.example.elderly.entity.Caregiver;
import com.example.elderly.mapper.CareGiverMapper;
import com.example.elderly.service.CaregiverService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
@lombok.RequiredArgsConstructor
public class CaregiverServiceImpl extends ServiceImpl<CareGiverMapper, Caregiver>implements CaregiverService {
    private final com.example.elderly.service.AdminAudit audit;
    private com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<Caregiver> filters(CaregiverQueryDTO dto) {
        var conditions=new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<Caregiver>();
        var queryWrapper = conditions.lambda();
        queryWrapper.like(StringUtils.hasText(dto.getPhone()),Caregiver::getPhone,dto.getPhone());
        queryWrapper.like(StringUtils.hasText(dto.getName()),
                Caregiver::getName,dto.getName())
                        .eq(StringUtils.hasText(dto.getPosition()),
                Caregiver::getPosition,dto.getPosition())
                        .eq(StringUtils.hasText(dto.getStatus()),
                Caregiver::getStatus,dto.getStatus())
                        ;
        return conditions;
    }

    @Override
    public java.util.Map<String,Object> stats(CaregiverQueryDTO dto) {
        var aggregate=filters(dto).select("""
            COUNT(*) AS total,
            COUNT(IF(status='ACTIVE',1,NULL)) AS active,
            COUNT(IF(gender='MALE',1,NULL)) AS male,
            COUNT(IF(gender='FEMALE',1,NULL)) AS female,
            COUNT(IF(gender IS NULL OR gender NOT IN ('MALE','FEMALE'),1,NULL)) AS unknown
            """);
        return baseMapper.selectMaps(aggregate).get(0);
    }

    @Override
    public IPage<Caregiver> pageList(CaregiverQueryDTO dto) {
        Page<Caregiver> page = new Page<>(dto.getPage(), dto.getSize());
        var queryWrapper=filters(dto).lambda();
        return this.page(page,queryWrapper.orderByDesc(Caregiver::getCreateTime).orderByDesc(Caregiver::getId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long addCaregiver(CaregiverSaveDTO dto) {
        Caregiver caregiver = new Caregiver();
        caregiver.setName(dto.getName());
        if(dto.getGender()!=null) caregiver.setGender(dto.getGender());
        caregiver.setAge(dto.getAge());
        caregiver.setPosition(dto.getPosition());
        caregiver.setPhone(dto.getPhone());
        caregiver.setAddress(dto.getAddress());
        caregiver.setStatus(dto.getStatus());
        com.example.elderly.care.CareAccess.state(save(caregiver));
        audit.record("陪护人员","INSERT","人员 #"+caregiver.getId());
        return caregiver.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean updateCaregiver(Long id, CaregiverSaveDTO dto) {
        Caregiver caregiver = lambdaQuery().eq(Caregiver::getId,id).last("FOR UPDATE").one();
        if(caregiver==null){
            throw new com.example.elderly.common.exception.BusinessException(404,"陪护人员不存在");
        }
        boolean statusChanged = dto.getStatus()!=null && !java.util.Objects.equals(dto.getStatus(),caregiver.getStatus());
        caregiver.setName(dto.getName());
        if(dto.getGender()!=null) caregiver.setGender(dto.getGender());
        caregiver.setAge(dto.getAge());
        caregiver.setPosition(dto.getPosition());
        caregiver.setPhone(dto.getPhone());
        caregiver.setAddress(dto.getAddress());
        caregiver.setStatus(dto.getStatus());
        com.example.elderly.care.CareAccess.state(updateById(caregiver));
        audit.record("陪护人员",statusChanged?"STATUS":"UPDATE","人员 #"+id);
        return true;
    }

    @Override
    @Transactional
    public boolean deleteCaregiver(Long id) {
        if(!removeById(id)) return false;
        audit.record("陪护人员","DELETE","人员 #"+id);
        return true;
    }
}
