package com.example.elderly.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import com.example.elderly.dto.community.CommunityQueryDTO;
import com.example.elderly.dto.community.CommunityReviewDTO;
import com.example.elderly.dto.community.CommunitySaveDTO;
import com.example.elderly.entity.CommunityRecord;
import java.util.List;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.ResponseEntity;

public interface CommunityRecordService extends IService<CommunityRecord> {
    IPage<CommunityRecord> pageList(CommunityQueryDTO dto);
    Long add(CommunitySaveDTO dto, List<MultipartFile> uploads);
    boolean edit(Long id, CommunitySaveDTO dto, List<MultipartFile> uploads);
    ResponseEntity<byte[]> download(Long id, String key);
    boolean deleteRecord(Long id);
    boolean review(Long id, CommunityReviewDTO dto);
}
