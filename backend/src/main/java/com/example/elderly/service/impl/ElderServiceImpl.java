package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.util.Map;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.example.elderly.dto.ElderDTO;
import com.example.elderly.entity.Elder;
import com.example.elderly.mapper.ElderMapper;
import com.example.elderly.service.ElderService;
import com.example.elderly.util.DataScopeUtil;
import com.example.elderly.util.LoginUserUtil;
import com.example.elderly.vo.PageVO;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.List;

@Service
public class ElderServiceImpl extends ServiceImpl<ElderMapper, Elder> implements ElderService {
    @jakarta.annotation.Resource
    private org.springframework.context.ApplicationEventPublisher careEvents;
    private void reassess(Long elder){
        if(careEvents!=null && elder!=null)careEvents.publishEvent(new com.example.elderly.care.CareChanged(elder));
    }


    @Resource
    private DataScopeUtil dataScopeUtil;

    private QueryWrapper<Elder> filters(String name, String phone, String gender, String residenceType) {
        var conditions = new QueryWrapper<Elder>();
        var wrapper = conditions.lambda();
        wrapper.like(StringUtils.hasText(name),
                Elder::getName,name);
        wrapper.like(StringUtils.hasText(phone),
                Elder::getPhone,phone);
        // 性别/居住类型：库里是编码，页面传的是中文标签，统一归一化后再比较
        if (StringUtils.hasText(gender)) {
            wrapper.eq(Elder::getGender, normalizeGender(gender));
        }
        if (StringUtils.hasText(residenceType)) {
            wrapper.eq(Elder::getResidenceType, normalizeResidenceType(residenceType));
        }
        // 数据范围过滤：非管理员仅能访问其服务关系内的老人
        List<Long> elderIds = dataScopeUtil.getAccessibleElderIds(LoginUserUtil.getUserId());
        if (elderIds != null) {
            if (elderIds.isEmpty()) {
                wrapper.in(Elder::getId, Collections.singletonList(-1L));
            } else {
                wrapper.in(Elder::getId, elderIds);
            }
        }
        wrapper.eq(Elder::getDeleted, 0);
        return conditions;
    }

    @Override
    public Map<String, Object> stats(String name, String phone, String gender, String residenceType) {
        return baseMapper.deviceCoverage(filters(name, phone, gender, residenceType));
    }

    @Override
    public PageVO<Elder> listPage(Integer page, Integer size, String name, String phone,
                                 String gender, String residenceType) {
        Page<Elder> pageObj = new Page<>(page, size);
        var wrapper = filters(name, phone, gender, residenceType).lambda().orderByAsc(Elder::getId);
        Page<Elder> elderPage = baseMapper.selectPage(pageObj, wrapper);
        if (!elderPage.getRecords().isEmpty()) {
            var records = elderPage.getRecords();
            var communities = new java.util.HashMap<Long, String>();
            baseMapper.communities(records.stream().map(Elder::getId).toList())
                    .forEach(row -> communities.put(row.getId(), row.getCommunity()));
            records.forEach(row -> row.setCommunity(communities.get(row.getId())));
        }
        PageVO<Elder> vo = new PageVO<>();
        vo.setTotal(elderPage.getTotal());
        vo.setList(elderPage.getRecords());
        return vo;
    }

    /** 男/女 -> MALE/FEMALE；已是编码则原样大写 */
    private static String normalizeGender(String gender) {
        String value = gender.trim();
        return switch (value) {
            case "男", "1" -> "MALE";
            case "女", "0", "2" -> "FEMALE";
            default -> value.toUpperCase();
        };
    }

    /** 中文居住类型 -> 库内编码 */
    private static String normalizeResidenceType(String residenceType) {
        String value = residenceType.trim();
        return switch (value) {
            case "常住" -> "PERMANENT";
            case "临时居住" -> "TEMPORARY";
            case "独居" -> "ALONE";
            case "与子女同住" -> "WITH_FAMILY";
            case "养老院" -> "NURSING_HOME";
            default -> value.toUpperCase();
        };
    }

    @Override
    public Long addElder(ElderDTO dto) {
        Elder elder = new Elder();
        elder.setName(dto.getName());
        elder.setGender(dto.getGender());
        elder.setAge(dto.getAge());
        elder.setIdCard(dto.getIdCard());
        elder.setBirthDate(dto.getBirthDate());
        elder.setEthnicity(dto.getEthnicity());
        elder.setPhone(dto.getPhone());
        elder.setAddress(dto.getAddress());
        // 居住类型是必填维度：空值会让「居住类型」筛选永远命中不到这条档案，兜底为常住
        elder.setResidenceType(StringUtils.hasText(dto.getResidenceType())
                ? normalizeResidenceType(dto.getResidenceType())
                : "PERMANENT");
        elder.setRemark(dto.getRemark());
        elder.setDeviceBound(false);
        save(elder);
        reassess(elder.getId());
        return elder.getId();
    }

    @Override
    public Boolean updateElder(Long id, ElderDTO dto) {
        Elder elder = getById(id);
        if(elder==null){
            throw new RuntimeException("该老人档案不存在");
        }
        elder.setName(dto.getName());
        elder.setGender(dto.getGender());
        elder.setAge(dto.getAge());
        elder.setIdCard(dto.getIdCard());
        elder.setBirthDate(dto.getBirthDate());
        elder.setEthnicity(dto.getEthnicity());
        elder.setPhone(dto.getPhone());
        elder.setAddress(dto.getAddress());
        // 编辑时如果没传居住类型，保留原值，别把它洗成空
        if (StringUtils.hasText(dto.getResidenceType())) {
            elder.setResidenceType(normalizeResidenceType(dto.getResidenceType()));
        }
        elder.setRemark(dto.getRemark());

        boolean saved=updateById(elder);
        if(saved)reassess(id);
        return saved;
    }

    @Override
    public Boolean deleteElder(Long id) {
        return removeById(id);
    }

    @Override
    public Elder getElderById(Long id) {
        Elder elder = getById(id);
        if (elder == null) {
            return null;
        }
        // 数据范围过滤：无权限访问该老人时返回 null（等同不存在）
        List<Long> elderIds = dataScopeUtil.getAccessibleElderIds(LoginUserUtil.getUserId());
        if (elderIds != null && !elderIds.contains(id)) {
            return null;
        }
        if (Integer.valueOf(1).equals(elder.getDeleted())) return null;
        baseMapper.communities(List.of(id)).forEach(row -> elder.setCommunity(row.getCommunity()));
        return elder;
    }
}
