package com.example.elderly.service;

import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.entity.SpaceInspection;
import com.example.elderly.mapper.SpaceMapper;
import com.example.elderly.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import java.util.*;

@Service
@RequiredArgsConstructor
public class InspectionFiles {
    private final PrivateFiles files;
    private final JdbcTemplate db;
    private final SpaceMapper spaces;
    private final DataScopeUtil scope;

    public void access(Long spaceId) {
        var space = spaces.selectById(spaceId);
        if (space == null) throw new BusinessException(404,"空间不存在");
        var ids = scope.getAccessibleElderIds(LoginUserUtil.getUserId());
        if (ids != null && (space.getElderId() == null || !ids.contains(space.getElderId())))
            throw new BusinessException(403,"无权查看此检查");
    }

    private boolean allowed(List<Long> scopeIds,Long resident){
        return scopeIds==null || (resident!=null && scopeIds.contains(resident));
    }
    private void residentAccess(long id){
        Long resident=db.queryForObject("SELECT resident_id FROM space_inspection WHERE id=?",Long.class,id);
        if(!allowed(scope.getAccessibleElderIds(LoginUserUtil.getUserId()),resident))
            throw new BusinessException(403,"当前入住人与该次检查的授权范围不一致");
    }
    private String folder(long id, String phase) { return "inspection/" + id + "/" + phase; }

    @Transactional
    public void add(long id, String phase, List<MultipartFile> uploads) {
        if (uploads == null || uploads.isEmpty()) return;
        if (!Set.of("BEFORE", "AFTER").contains(phase)) throw new BusinessException(400, "检查阶段错误");
        var ids = db.queryForList("SELECT space_id FROM space_inspection WHERE id=? FOR UPDATE", Long.class, id);
        if (ids.isEmpty()) throw new BusinessException(404, "检查不存在");
        access(ids.get(0));
        residentAccess(id);
        var keys = db.queryForList("SELECT storage_key FROM inspection_attachment WHERE inspection_id=? AND phase=? FOR UPDATE", String.class,id,phase);
        for (var upload : uploads) {
            var f = files.store(folder(id,phase), upload, false);
            if (keys.contains(f.key())) continue;
            if (keys.size() >= 3) throw new BusinessException(400,"整改前后各限3个附件");
            db.update("INSERT INTO inspection_attachment(inspection_id,phase,original_name,content_type,storage_key,uploaded_by) VALUES (?,?,?,?,?,?)",
                id,phase,f.name(),f.type(),f.key(),LoginUserUtil.getUserId());
            keys.add(f.key());
        }
    }

    public void attach(long spaceId, List<SpaceInspection> records) {
        access(spaceId);
        var permitted=scope.getAccessibleElderIds(LoginUserUtil.getUserId());
        Map<Long,SpaceInspection> byId = new HashMap<>();
        for (var record: records) byId.put(record.getId(), record);
        for (var file: db.queryForList("SELECT a.id,a.phase,a.original_name AS name,a.content_type AS mime,a.inspection_id AS parent FROM inspection_attachment a JOIN space_inspection i ON i.id=a.inspection_id WHERE i.space_id=? ORDER BY a.id",spaceId)) {
            var record = byId.get(((Number)file.get("parent")).longValue());
            if (record != null && allowed(permitted,record.getResidentId())) record.getAttachments().add(file);
        }
    }

    public ResponseEntity<byte[]> download(long id) {
        var rows = db.queryForList("SELECT a.*,i.space_id FROM inspection_attachment a JOIN space_inspection i ON i.id=a.inspection_id WHERE a.id=?", id);
        if (rows.isEmpty()) throw new BusinessException(404,"附件不存在");
        var f = rows.get(0);
        access((Long)f.get("space_id"));
        residentAccess((Long)f.get("inspection_id"));
        return files.read(folder((Long)f.get("inspection_id"),(String)f.get("phase")),(String)f.get("storage_key"),(String)f.get("content_type"));
    }

    public void cleanup(Long spaceId) {
        for (var f : db.queryForList("SELECT a.* FROM inspection_attachment a JOIN space_inspection i ON i.id=a.inspection_id WHERE i.space_id=? FOR UPDATE",spaceId))
            files.removeAfterCommit(folder((Long)f.get("inspection_id"),(String)f.get("phase")),(String)f.get("storage_key"));
    }
}
