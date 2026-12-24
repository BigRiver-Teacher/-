package com.example.elderly.service.notice;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.example.elderly.care.CareSettings;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.service.AdminAudit;
import com.example.elderly.util.LoginUserUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.*;
import static com.example.elderly.care.CareAccess.*;

@Service
@RequiredArgsConstructor
public class ExternalOutbox {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final CareSettings care;
    private final GatewayDispatcher gateway;
    private final AdminAudit audit;

    public void enqueue(String key, long user, Long familyElder, String elderName, String scene,
                        String channel, String content, LocalDateTime due, String source) {
        String code = channel.toUpperCase(Locale.ROOT);
        db.update("""
            INSERT INTO push_log(delivery_key,recipient_user,recipient_elder,elder_name,scence,channel,content,
              full_content,time,due_at,status,source_kind,recipient,family_phone)
            SELECT ?,?,?,?,?,?,LEFT(?,500),?,NOW(),?,'PENDING',?,
              CASE ? WHEN 'EMAIL' THEN email WHEN 'WECHAT' THEN CONCAT('user:',id) ELSE phone END,
              IF(? IS NOT NULL AND ? IN ('PHONE','SMS'),phone,NULL)
              FROM user WHERE id=? AND status='active' AND deleted=0
            ON DUPLICATE KEY UPDATE id=push_log.id
            """, user+":"+key+":"+code,user,familyElder,elderName,scene,code,content,content,due,source,
                code,familyElder,code,user);
    }

    private record Job(long id, String channel, String recipient, String content, String key, Long operator,
                       int attempt, String history, String status, boolean valid, LocalDateTime claim) {}
    private Job lock(long id) {
        var rows = db.query("""
                SELECT p.*, COALESCE(p.recipient,p.family_phone) AS address,
                 (p.recipient_user IS NULL OR EXISTS(SELECT 1 FROM user u WHERE u.id=p.recipient_user AND u.status='active'
                    AND u.deleted=0 AND CASE p.channel WHEN 'EMAIL' THEN u.email WHEN 'WECHAT' THEN CONCAT('user:',u.id)
                    ELSE u.phone END <=> p.recipient)) AND
                 (p.recipient_elder IS NULL OR EXISTS(SELECT 1 FROM elder_family f WHERE f.elder_id=p.recipient_elder
                    AND f.family_user_id=p.recipient_user AND f.is_deleted=0 AND f.is_push=1)) AS valid_recipient
                FROM push_log p WHERE p.id=? AND p.is_deleted=0 FOR UPDATE
                """, (r,i) -> new Job(id, Objects.toString(r.getString("channel"), "").toUpperCase(Locale.ROOT),
                r.getString("address"), Objects.requireNonNullElse(r.getString("full_content"), Objects.toString(r.getString("content"), "")),
                Objects.toString(r.getString("delivery_key"), "legacy:"+id), r.getObject("requested_by", Long.class),
                r.getInt("retry_count"), r.getString("retry_history"), r.getString("status"), r.getBoolean("valid_recipient"),
                r.getObject("claimed_at",LocalDateTime.class)), id);
        if (rows.isEmpty()) throw new BusinessException(404,"推送记录不存在");
        return rows.get(0);
    }
    private JSONArray history(Job job) {
        try {
            var entries = JSON.parseArray(job.history());
            return entries == null ? new JSONArray() : entries;
        } catch (RuntimeException invalid) { throw new BusinessException(400,"原始重试历史格式异常"); }
    }

    @Transactional
    public String retry(long id) {
        var job = lock(id);
        state(job.attempt() < 3 && ("FAILED".equalsIgnoreCase(job.status()) || "FAIL".equalsIgnoreCase(job.status())));
        history(job);
        long actor = LoginUserUtil.getUserId();
        audit.record("推送日志", "RETRY", "推送 #"+id+" 第"+(job.attempt()+1)+"次重试请求");
        boolean simulate = !gateway.available(job.channel()) || job.channel().equals("APP") || job.channel().equals("PUSH");
        db.update("""
            UPDATE push_log SET first_failure=COALESCE(first_failure,response), retry_count=retry_count+1,
              requested_by=?, delivery_key=COALESCE(delivery_key,?), claimed_at=NULL, due_at=NOW(),
              status=IF(?,status,'PENDING') WHERE id=?
            """, actor, job.key(), simulate, id);
        if (!simulate) return "PENDING";
        // Keep the original failure and response visible when no actual delivery was made.
        var outcome = new GatewayDispatcher.Outcome("SIMULATED", "未配置外部服务商或缺少站内接收账号，未发送消息", null);
        finish(lock(id), outcome, 0, true);
        return outcome.status();
    }

    private static final String READY = """
        delivery_key IS NOT NULL AND is_deleted=0 AND due_at<=NOW()
        AND (status='PENDING' OR (status='SENDING' AND claimed_at<DATE_SUB(NOW(), INTERVAL 2 MINUTE)))
        AND (? OR COALESCE(source_kind,'CARE')<>'CARE' OR requested_by IS NOT NULL)
        """;
    @Scheduled(fixedDelayString="${app.notice.poll-ms:5000}")
    public void dispatch() {
        for (var id : db.queryForList("SELECT id FROM push_log WHERE "+READY+" ORDER BY due_at,id LIMIT 100", Long.class,care.isEnabled())) {
            Job job = tx.execute(s -> {
                if (db.update("UPDATE push_log SET status='SENDING',claimed_at=NOW() WHERE id=? AND "+READY,id,care.isEnabled())!=1) return null;
                return lock(id);
            });
            if (job == null) continue;
            long start = System.nanoTime();
            var outcome = job.valid() ? gateway.send(job.channel(),job.recipient(),job.content(),job.key())
                    : new GatewayDispatcher.Outcome("FAILED","接收账号、地址或授权已变化",null);
            long duration = (System.nanoTime()-start)/1_000_000;
            tx.executeWithoutResult(s -> {
                var current = lock(id);
                if ("SENDING".equals(current.status()) && Objects.equals(job.claim(),current.claim()))
                    finish(job, outcome, duration, false);
            });
        }
    }

    private void finish(Job job, GatewayDispatcher.Outcome outcome, long duration, boolean preserve) {
        String attempts = job.history();
        if (job.attempt()>0) {
            var history = history(job);
            history.add(Map.of("attempt",job.attempt(),"time",LocalDateTime.now().withNano(0).toString(),
                    "status",outcome.status().toLowerCase(Locale.ROOT),"error",outcome.reason(),
                    "requestId",Objects.toString(outcome.requestId(),"")));
            attempts = history.toJSONString();
        }
        db.update("""
                UPDATE push_log SET retry_history=?,status=IF(?,status,?),response=IF(?,response,?),
                 duration=IF(?,duration,?),provider_request_id=IF(?,provider_request_id,?),
                 first_failure=IF(?='FAILED',COALESCE(first_failure,?),first_failure),claimed_at=NULL WHERE id=?
                """, attempts,preserve,outcome.status(),preserve,outcome.reason(),preserve,duration,preserve,
                outcome.requestId(),outcome.status(),outcome.reason(),job.id());
        audit.write(job.operator(),"推送日志","DELIVERY","推送 #"+job.id()+(job.attempt()==0 ? " 初次投递 · " : " 第"+job.attempt()+"次重试 · ")+outcome.status(),outcome.status());
    }
}
