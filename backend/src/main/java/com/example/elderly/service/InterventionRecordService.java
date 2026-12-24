package com.example.elderly.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.example.elderly.dto.intervention.InterventionRecordSaveDTO;
import com.example.elderly.entity.InterventionRecord;
import com.example.elderly.vo.PageVO;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;
import java.util.List;

public interface InterventionRecordService extends IService<InterventionRecord> {
    Long saveRecord(Long id, InterventionRecordSaveDTO dto, List<MultipartFile> files);
    ResponseEntity<byte[]> download(Long id, String key);

    PageVO<InterventionRecord> listByInterventionId(Long interventionId, Integer page, Integer size);
}
