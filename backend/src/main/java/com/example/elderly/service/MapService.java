package com.example.elderly.service;

import com.example.elderly.dto.map.MapElderDTO;

import java.util.List;

/**
 * 地图预览数据服务。
 */
public interface MapService {

    /** 老人 + 服务专家 + 服务陪护（按老人分组） */
    List<MapElderDTO> listEldersWithRelations();
}
