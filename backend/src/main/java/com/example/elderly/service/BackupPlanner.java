package com.example.elderly.service;

import com.example.elderly.common.BackupTypeEnum;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.dto.BackupOperateDTO;
import com.example.elderly.entity.DataBackup;
import com.example.elderly.util.LoginUserUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

@Service
@Slf4j
@RequiredArgsConstructor
public class BackupPlanner {
    private final JdbcTemplate db;
    private final TransactionTemplate transaction;
    private final IDataBackupService backups;
    private final AdminAudit audit;

    public record Plan(String frequency, String time, int day, int retention) {
        public LocalDateTime next(LocalDateTime at) {
            if (frequency==null || !List.of("daily","weekly","monthly","disabled").contains(frequency)
                    || day<1 || day>("weekly".equals(frequency)?7:31) || retention<1 || retention>3650)
                throw new BusinessException(400,"请检查备份周期、执行日和保留天数");
            if ("disabled".equals(frequency)) return null;
            LocalTime t;
            try {
                if(time==null || time.length()!=5)throw new IllegalArgumentException();
                t=LocalTime.parse(time);
            } catch(RuntimeException invalid) {throw new BusinessException(400,"执行时间应为 HH:mm");}
            LocalDate date=at.toLocalDate();
            if ("weekly".equals(frequency)) date=date.with(TemporalAdjusters.nextOrSame(DayOfWeek.of(day)));
            if ("monthly".equals(frequency)) date=date.withDayOfMonth(Math.min(date.lengthOfMonth(),day));
            if (date.atTime(t).isAfter(at)) return date.atTime(t);
            return switch (frequency) {
                case "weekly" -> date.plusWeeks(1).atTime(t);
                case "monthly" -> {
                    LocalDate month=date.plusMonths(1);
                    yield month.withDayOfMonth(Math.min(day,month.lengthOfMonth())).atTime(t);
                }
                default -> date.plusDays(1).atTime(t);
            };
        }
    }
    private record Saved(Plan plan,LocalDateTime next) {}
    private Saved load(boolean lock) {
        return db.query("SELECT * FROM backup_plan WHERE id=1"+(lock?" FOR UPDATE":""), (row,i) ->
            new Saved(new Plan(row.getString("frequency"),row.getString("run_time"),row.getInt("run_day"),
                row.getInt("retention")),row.getObject("next_run",LocalDateTime.class)))
            .stream().findFirst().orElse(new Saved(new Plan("disabled","02:00",1,30),null));
    }

    public Map<String,Object> details() {
        Saved current=load(false);
        return Map.of("plan",current.plan(), "next",current.next()==null?"":current.next(),
            "runs",db.queryForList("SELECT * FROM backup_run ORDER BY id DESC LIMIT 30"));
    }

    @Transactional
    public void save(Plan plan) {
        LocalDateTime next=plan.next(LocalDateTime.now());
        db.update("""
            INSERT INTO backup_plan (id,frequency,run_time,run_day,retention,next_run,updated_by) VALUES (1,?,?,?,?,?,?)
            ON DUPLICATE KEY UPDATE frequency=VALUES(frequency),run_time=VALUES(run_time),run_day=VALUES(run_day),
            retention=VALUES(retention),next_run=VALUES(next_run),updated_by=VALUES(updated_by)
            """,plan.frequency(),plan.time()==null?"02:00":plan.time(),plan.day(),plan.retention(),next,LoginUserUtil.getUserId());
        audit.record("定时备份","UPDATE",plan.frequency()+" "+plan.time()+" 保留 "+plan.retention()+" 天");
    }

    // 行锁与唯一执行时间共同防重。服务离线期间漏掉的多次计划只补跑一次。
    private Saved claim() {
        var saved=load(true);
        var now=LocalDateTime.now();
        db.update("UPDATE backup_run SET status='FAILED',failure='上次任务中断或超时',finished_at=? WHERE status='RUNNING' AND started_at<?",
                now,now.minusHours(6));
        if (saved.next()==null || saved.next().isAfter(now) ||
                db.queryForObject("SELECT COUNT(*) FROM backup_run WHERE status='RUNNING'",Long.class)>0) return null;
        db.update("UPDATE backup_plan SET next_run=? WHERE id=1",saved.plan().next(now));
        if(db.queryForObject("SELECT COUNT(*) FROM backup_run WHERE scheduled_at=?",Long.class,saved.next())>0)return null;
        db.update("INSERT INTO backup_run(scheduled_at,started_at,status) VALUES(?,?,'RUNNING')",saved.next(),now);
        return saved;
    }

    @Scheduled(fixedDelayString="${app.backup.poll-ms:30000}",initialDelay=5000)
    public void tick() {
        Saved slot=transaction.execute(status->claim());
        if(slot==null)return;
        DataBackup backup=null;
        try {
            BackupOperateDTO request=new BackupOperateDTO();
            request.setType(BackupTypeEnum.FULL);
            backup=backups.createScheduledBackup(request,slot.next());
            verifyIsolated(backup.getId());
            if (db.update("UPDATE backup_run SET status='SUCCESS',finished_at=? WHERE scheduled_at=? AND status='RUNNING'",
                    LocalDateTime.now(),slot.next()) != 1) return;
        } catch (Exception error) {
            log.warn("自动备份或隔离验证失败",error);
            String reason=error instanceof BusinessException?error.getMessage():"请检查数据库权限、客户端和存储空间";
            db.update("UPDATE backup_run SET status='FAILED',finished_at=?,backup_id=?,file_name=?,failure=? WHERE scheduled_at=? AND status='RUNNING'",
                    LocalDateTime.now(),backup==null?null:backup.getId(),backup==null?null:backup.getFileName(),
                    (backup==null?"生成失败，":"隔离验证失败，")+reason,slot.next());
            return;
        }
        // 仅清理旧计划产生并已验证的备份，保留本次可用文件和所有手动备份。
        try {
            for (Long id : db.queryForList("""
                SELECT backup_id FROM backup_run WHERE status='SUCCESS' AND cleaned_at IS NULL AND finished_at<?
                AND backup_id<>? AND id < (SELECT MAX(id) FROM backup_run WHERE status='SUCCESS')
                """,Long.class,LocalDateTime.now().minusDays(slot.plan().retention()),backup.getId())) {
                if(backups.removeBackup(id)) db.update("UPDATE backup_run SET cleaned_at=NOW() WHERE backup_id=?",id);
            }
        } catch (RuntimeException ex) {
            log.warn("清理过期计划备份失败",ex);
            db.update("UPDATE backup_run SET failure='备份可用，清理旧文件失败' WHERE scheduled_at=?",slot.next());
        }
    }

    private void verifyIsolated(long id) {
        String schema="elderly_care_e2e_verify_"+UUID.randomUUID().toString().replace("-","");
        db.execute("CREATE DATABASE "+schema+" CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        try {
            backups.restoreBackupToDatabase(id,schema);
            for(String table:List.of("user","alert","elder","backup_plan"))
                db.queryForObject("SELECT COUNT(*) FROM "+schema+"."+table,Long.class);
        } finally {
            // 只回收本次成功新建的临时验证库，不接受外部传入的库名。
            db.execute("DROP DATABASE "+schema);
        }
    }
}
