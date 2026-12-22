package com.example.elderly.service.impl;

import com.alibaba.fastjson2.JSON;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.example.elderly.dto.community.CommunityQueryDTO;
import com.example.elderly.dto.community.CommunityReviewDTO;
import com.example.elderly.dto.community.CommunitySaveDTO;
import com.example.elderly.entity.CommunityRecord;
import com.example.elderly.mapper.CommunityRecordMapper;
import com.example.elderly.service.CommunityRecordService;
import com.example.elderly.util.DateParseUtil;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import com.example.elderly.service.PrivateFiles;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.care.CareAccess;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.ResponseEntity;
import static com.example.elderly.care.CareAccess.*;

@Service
@lombok.RequiredArgsConstructor
public class CommunityRecordServiceImpl extends ServiceImpl<CommunityRecordMapper,CommunityRecord> implements CommunityRecordService {
    private final com.example.elderly.service.AdminAudit audit;


    private final PrivateFiles files;
    private final CareAccess access;

    // 沿用字符串数组，旧文件名原样保留。新增项为内容标识和原文件名，目录由台账 ID 隔离。
    private static List<String> entries(String json) {
        if (!StringUtils.hasText(json) || "null".equals(json)) return List.of();
        try {
            var values = JSON.parseArray(json, String.class);
            if (values != null && !values.contains(null)) return values;
        } catch (RuntimeException ignored) { }
        throw new BusinessException(409, "原附件格式无法识别，请先核对原始台账");
    }

    private void attachments(CommunityRecord record, List<String> keep, List<MultipartFile> uploads) {
        if (uploads == null) uploads = List.of();
        if (keep == null && uploads.isEmpty()) return;
        var old = entries(record.getAttachments());
        var next = new ArrayList<>(keep == null ? old : keep);
        check(old.containsAll(next) && new HashSet<>(next).size() == next.size(), "附件不属于当前台账或重复，请刷新");
        check(next.size() + uploads.size() <= 5, "每条记录最多 5 个附件");
        for (var upload : uploads) {
            var saved = files.storeCommunity(record.getId(), upload);
            check(next.stream().noneMatch(value -> value.startsWith(saved.key() + ":")), "请勿重复上传相同文件");
            next.add(saved.key() + ":" + saved.name());
        }
        String json = JSON.toJSONString(next);
        check(json.length() <= 1000, "附件名称总长度超限，请缩短文件名");
        record.setAttachments(json);
        for (String entry:next) if (!old.contains(entry))
            audit.record("社区台账","ATTACH_ADD","台账 #"+record.getId()+" 附件 "+entry.substring(0,64));
        for (String value : old) {
            if (!value.matches("[0-9a-f]{64}:.+")) continue;
            String key = value.substring(0, 64);
            if (next.stream().noneMatch(entry -> entry.startsWith(key + ":"))) {
                files.removeAfterCommit("community/" + record.getId(), key);
                audit.record("社区台账","ATTACH_REMOVE","台账 #"+record.getId()+" 附件 "+key);
            }
        }
    }

    @Override
    public ResponseEntity<byte[]> download(Long id, String key) {
        var record = getById(id);
        if (record == null || !key.matches("[0-9a-f]{64}")) throw new BusinessException(404, "台账附件不存在");
        String entry = entries(record.getAttachments()).stream().filter(value -> value.startsWith(key + ":"))
                .findFirst().orElseThrow(() -> new BusinessException(404, "附件不属于该台账"));
        return files.read("community/" + id, key, PrivateFiles.communityType(entry.substring(65)));
    }

    @Override
    public IPage<CommunityRecord> pageList(CommunityQueryDTO dto) {
        Page<CommunityRecord> page = new Page<>(dto.getPage(), dto.getSize());
        LambdaQueryWrapper<CommunityRecord> wrapper = new LambdaQueryWrapper<>();
        if(StringUtils.hasText(dto.getElderName())){
           wrapper.like(CommunityRecord::getElderName,dto.getElderName().trim());
        }
        if(StringUtils.hasText(dto.getHandler())){
           wrapper.like(CommunityRecord::getHandler,dto.getHandler().trim());
        }
        // 处理结果在库里是自由文本（如「已上门探访，…」），只能模糊匹配
        if(StringUtils.hasText(dto.getResult())){
           wrapper.like(CommunityRecord::getResult,dto.getResult().trim());
        }
        // 审核状态/告警类型是编码，必须精确匹配：库里是 PENDING_REVIEW / APPROVED / REJECTED
        if(StringUtils.hasText(dto.getReviewStatus())){
            wrapper.eq(CommunityRecord::getReviewStatus,dto.getReviewStatus().trim().toUpperCase());
        }
        if(StringUtils.hasText(dto.getAlertType())){
            wrapper.eq(CommunityRecord::getAlertType,dto.getAlertType().trim().toUpperCase());
        }
        // 时间区间：页面原来只在前端过滤已加载数据
        LocalDate startDate = DateParseUtil.parseDate(dto.getStartDate());
        LocalDate endDate = DateParseUtil.parseDate(dto.getEndDate());
        if (startDate != null) {
            wrapper.ge(CommunityRecord::getTime, startDate.atStartOfDay());
        }
        if (endDate != null) {
            wrapper.lt(CommunityRecord::getTime, endDate.plusDays(1).atStartOfDay());
        }
        wrapper.orderByDesc(CommunityRecord::getFullTime).orderByDesc(CommunityRecord::getId);
        return baseMapper.selectPage(page,wrapper);
    }

    @Override
    @Transactional
    public Long add(CommunitySaveDTO dto, List<MultipartFile> uploads) {
        CommunityRecord record = new CommunityRecord();
        record.setCode("CM"+ UUID.randomUUID().toString().substring(0,8));
        record.setElderName(dto.getElderName());
        record.setAlertType(dto.getAlertType());
        record.setAction(dto.getAction());
        var actor = access.actor();
        record.setHandler(actor.name());
        record.setHandlerId(String.valueOf(actor.id()));
        record.setResult(dto.getResult());
        record.setDescription(dto.getDescription());
        record.setCommunity(dto.getCommunity());
        record.setAlertCode(dto.getAlertCode());
        record.setReviewStatus("PENDING_REVIEW");
        LocalDateTime now = LocalDateTime.now();
        record.setTime(now);
        record.setFullTime(now);
        state(save(record));
        attachments(record, dto.getAttachments(), uploads);
        if (record.getAttachments() != null) state(updateById(record));
        audit.record("社区台账","INSERT","台账 #"+record.getId());
        return record.getId();
    }

    @Override
    @Transactional
    public boolean edit(Long id, CommunitySaveDTO dto, List<MultipartFile> uploads) {
        CommunityRecord record = lambdaQuery().eq(CommunityRecord::getId, id).last("FOR UPDATE").one();
        if(record==null){
            return false;
        }
        check(!"approved".equalsIgnoreCase(record.getReviewStatus()), "已审核通过的台账不可编辑");
        record.setElderName(dto.getElderName());
        record.setAlertType(dto.getAlertType());
        record.setAction(dto.getAction());
        record.setResult(dto.getResult());
        record.setDescription(dto.getDescription());
        if (dto.getCommunity() != null) record.setCommunity(dto.getCommunity());
        if (dto.getAlertCode() != null) record.setAlertCode(dto.getAlertCode());
        attachments(record, dto.getAttachments(), uploads);
        state(updateById(record));
        audit.record("社区台账","UPDATE","台账 #"+id);
        return true;
    }

    @Override
    @Transactional
    public boolean review(Long id, CommunityReviewDTO dto) {
        CommunityRecord record = getById(id);
        if(record==null){
            return false;
        }
        record.setReview(dto.getReview() != null ? dto.getReview() : dto.getReviewer());
        record.setReviewStatus(dto.getReviewStatus());
        record.setReviewTime(LocalDateTime.now());
        record.setRejectReason(dto.getRejectReason());
        state(updateById(record));
        audit.record("社区台账","STATUS","台账 #"+id);
        return true;
    }

    @Override
    @Transactional
    public boolean deleteRecord(Long id) {
        var record = lambdaQuery().eq(CommunityRecord::getId, id).last("FOR UPDATE").one();
        if (record == null) return false;
        attachments(record, List.of(), List.of());
        state(removeById(id));
        audit.record("社区台账","DELETE","台账 #"+id);
        return true;
    }
}
