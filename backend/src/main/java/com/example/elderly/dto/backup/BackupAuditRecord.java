package com.example.elderly.dto.backup;

import java.time.LocalDateTime;

/**
 * 备份/恢复审计记录（仅用于结构化日志输出）。
 * 之前因 .gitignore 的 `backup/` 规则误匹配本包目录，文件未入库，导致 DataBackupServiceImpl 编译失败。
 */
public record BackupAuditRecord(
        LocalDateTime time,
        Long backupId,
        String action,
        String outcome,
        String checksum
) {
}
