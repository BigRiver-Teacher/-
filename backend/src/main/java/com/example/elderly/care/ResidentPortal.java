package com.example.elderly.care;

import com.example.elderly.annotation.RequireRole;
import com.example.elderly.common.Result;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.mapper.ElderMapper;
import com.example.elderly.service.SosService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

import static com.example.elderly.care.CareAccess.*;

@RestController
@RequestMapping("/api/resident")
@RequireRole("resident")
@RequiredArgsConstructor
public class ResidentPortal {
    private final CareAccess access;
    private final ElderMapper elders;
    private final SosService sos;
    private final CareSettings settings;
    private final ResidentVoice voice;
    private final LocalVoiceRecognizer recognizer;
    private final DispatchLocation location;

    public record HelpRequest(String requestId, Long elderId) {}
    public record VoiceRequest(String requestId, String text) {}

    @PostMapping("/voice")
    @Transactional
    public Result<Map<String,String>> voice(@RequestBody VoiceRequest request) {
        var actor = access.actor();
        long elder = boundElder(actor);
        access.lock(elder);
        allow(boundElder(actor) == elder);
        return Result.success(voice.submit(actor,elder,request.requestId(),request.text()));
    }

    @GetMapping("/voice/status")
    public Result<Boolean> voiceStatus() {
        boundElder(access.actor());
        return Result.success(recognizer.ready());
    }

    @PostMapping("/voice/audio/{mode}")
    public Result<Map<String,Object>> voiceAudio(@PathVariable String mode, jakarta.servlet.http.HttpServletRequest request) throws java.io.IOException {
        boundElder(access.actor());
        check("application/octet-stream".equals(request.getContentType()), "请发送 PCM 音频");
        byte[] audio = request.getInputStream().readNBytes(256001);
        return Result.success(recognizer.recognize(mode, audio));
    }

    private long boundElder(Actor actor) {
        allow(actor.resident());
        var ids = access.ids(actor);
        if (ids.size() != 1) throw new BusinessException(409, "账号尚未绑定本人档案，请联系管理员");
        return ids.get(0);
    }

    @GetMapping("/home")
    public Result<Map<String, Object>> home(HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        var actor = access.actor();
        long elder = boundElder(actor);
        var result = new LinkedHashMap<String, Object>();
        result.put("person", access.one("SELECT name,address FROM elder WHERE id=? AND deleted=0", elder));
        result.put("caregiver", access.find("""
            SELECT p.name,u.phone FROM care_primary p JOIN user u ON u.id=p.user_id
            WHERE p.elder_id=? AND u.deleted=0 AND u.status='active'
            """, elder));
        result.put("visits", access.db.queryForList("""
            SELECT v.starts,v.ends,v.status,c.name AS caregiver FROM care_visit v
            LEFT JOIN caregiver c ON c.id=v.caregiver_id
            WHERE v.elder_id=? AND v.is_deleted=0 AND v.starts>=? AND v.starts<?
            ORDER BY v.starts,v.id
            """, elder, now().toLocalDate().atStartOfDay(), now().toLocalDate().plusDays(1).atStartOfDay()));
        var progress = access.find("""
            SELECT CAST(a.id AS CHAR) AS id,a.workflow_node AS node,a.create_time AS created,
                a.alert_type,a.business_source,a.responded_at,a.departed_at,a.eta,a.eta_updated_at,a.arrived_at,
                u.real_name AS accepted_by,a.escalated_at
            FROM alert a LEFT JOIN user u ON u.id=a.handler_id
            WHERE a.elder_id=? AND a.is_deleted=0 AND a.workflow_node IS NOT NULL
            ORDER BY (a.workflow_node='CLOSED'),a.create_time DESC,a.id DESC LIMIT 1
            """, elder);
        if (progress.get("responded_at") != null && progress.get("arrived_at") == null
            && ("VERIFY".equals(progress.get("node")) || "HANDLE".equals(progress.get("node"))))
            progress.put("dispatchLocation",location.snapshot(Long.parseLong(str(progress,"id"))));
        result.put("alert", progress);
        result.put("serverTime", now());
        result.put("demo", settings.isDemo());
        return Result.success(result);
    }

    @GetMapping("/alerts/{id}/dispatch-location")
    public Result<DispatchLocation.Position> position(@PathVariable long id, HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        return Result.success(location.read(id));
    }

    @PostMapping("/sos")
    @Transactional
    public Result<String> help(@RequestBody HelpRequest body) {
        var actor = access.actor();
        check(body.elderId() == null, "求助人由登录账号确定");
        long elder = boundElder(actor);
        access.lock(elder);
        allow(boundElder(actor) == elder);
        var request = new CareRequests(access, actor.id(), required(body.requestId(), 64), "resident-sos");
        String prior = request.begin(elder);
        if (prior != null) return Result.success(prior);
        var active = access.find("""
            SELECT CAST(id AS CHAR) AS id FROM alert WHERE elder_id=? AND initiator_id=?
            AND business_source='RESIDENT_SOS' AND workflow_node IN ('WAIT','VERIFY','HANDLE','REVIEW')
            AND is_deleted=0 ORDER BY id DESC LIMIT 1
            """, elder, actor.id());
        var person = elders.selectById(elder);
        allow(person != null);
        String id = active.isEmpty() ? String.valueOf(sos.triggerResident(person).get("alertId")) : str(active, "id");
        request.finish(id);
        return Result.success(id);
    }
}
