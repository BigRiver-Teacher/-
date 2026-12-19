package com.example.elderly.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.example.elderly.dto.space.SpaceInspectionSaveDTO;
import com.example.elderly.entity.SpaceInspection;

import java.util.List;

public interface SpaceInspectionService extends IService<SpaceInspection> {
    com.example.elderly.entity.Space addInspection(SpaceInspectionSaveDTO dto,
        List<org.springframework.web.multipart.MultipartFile> before,
        List<org.springframework.web.multipart.MultipartFile> after);

    List<SpaceInspection> listBySpaceId(Long spaceId);
}
