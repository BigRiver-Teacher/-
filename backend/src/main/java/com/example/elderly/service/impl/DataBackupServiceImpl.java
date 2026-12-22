package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.example.elderly.common.BackupStatusEnum;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.dto.BackupOperateDTO;
import com.example.elderly.dto.PageQueryDTO;
import com.example.elderly.entity.DataBackup;
import com.example.elderly.dto.backup.BackupAuditRecord;
import com.example.elderly.mapper.DataBackupMapper;
import com.example.elderly.service.IDataBackupService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.HexFormat;
import java.time.LocalDateTime;
import java.util.stream.Collectors;

@Service
public class DataBackupServiceImpl extends ServiceImpl<DataBackupMapper, DataBackup> implements IDataBackupService {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DataBackupServiceImpl.class);
    @Value("${app.backup.dir:backup}")
    private String backupDir;

    @Value("${app.backup.mysqldump:mysqldump}")
    private String dumpProgram;

    @Value("${app.backup.mysql:mysql}")
    private String mysqlProgram;

    @Value("${spring.datasource.url}")
    private String jdbcUrl;

    @Value("${spring.datasource.username}")
    private String username;

    @Value("${spring.datasource.password:}")
    private String password;

    @Value("${app.backup.timeout-seconds:120}")
    private long timeoutSeconds;

    @jakarta.annotation.Resource
    private javax.sql.DataSource dataSource;

    @Override
    public IPage<DataBackup> pageList(PageQueryDTO dto) {
        try {
            ensureMetadataColumns();
        } catch (SQLException ex) {
            throw new BusinessException(500, "无法初始化备份元数据");
        }
        Page<DataBackup> page = new Page<>(Long.valueOf(dto.getPage()), Long.valueOf(dto.getSize()));
        baseMapper.selectPage(page, new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<DataBackup>()
                .orderByDesc(DataBackup::getId));
        if (!page.getRecords().isEmpty()) {
            var ids = page.getRecords().stream().map(DataBackup::getId).toList();
            var results = baseMapper.verifications(ids).stream()
                    .collect(Collectors.toMap(DataBackup::getId, DataBackup::getVerification));
            page.getRecords().forEach(backup -> backup.setVerification(results.get(backup.getId())));
        }
        return page;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DataBackup createBackup(BackupOperateDTO dto) {
        return createScheduledBackup(dto, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DataBackup createScheduledBackup(BackupOperateDTO dto, LocalDateTime slot) {
        if (dto.getType() == null || !"full".equals(dto.getType().getCode())) {
            throw new BusinessException(400, "当前仅支持全量备份");
        }
        Path partial = null;
        Path target = null;
        try {
            ensureMetadataColumns();
            Path directory = resolveBackupDir();
            String database = databaseName();
            String timestamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS"));
            String fileName = dto.getType().getCode() + "_" + timestamp + "_" + java.util.UUID.randomUUID() + ".sql";
            target = directory.resolve(fileName);
            partial = directory.resolve(fileName + ".partial");
            runDump(database, partial);
            if (!Files.isRegularFile(partial) || Files.size(partial) == 0) {
                throw new IOException("备份程序未生成有效 SQL 文件");
            }
            String checksum = sha256(partial);
            long byteSize = Files.size(partial);
            Files.move(partial, target);

            DataBackup record = new DataBackup();
            record.setFileName(fileName);
            record.setBackupTime(java.time.LocalDateTime.now());
            record.setType(dto.getType().getCode());
            record.setFileSize(Long.toString(byteSize));
            record.setChecksum(checksum);
            record.setDatabaseVersion(databaseVersion());
            record.setStatus(BackupStatusEnum.SUCCESS.getCode());
            record.setFilePath(target.toAbsolutePath().toString());
            if (!save(record)) throw new IOException("备份记录写入失败");
            // 与文件记录在同一事务关联，验证完成前不允许直接覆盖当前库。
            if (slot != null && baseMapper.attach(slot, record) != 1) throw new IOException("备份任务状态已变化");
            audit(record, "CREATE", "SUCCESS");
            return record;
        } catch (Exception ex) {
            if (partial != null) deleteQuietly(partial);
            if (target != null) deleteQuietly(target);
            audit(null, "CREATE", "FAILED");
            log.warn("备份创建失败，异常类型={}", ex.getClass().getSimpleName());
            throw new BusinessException(500, safeFailure(ex));
        }
    }

    private synchronized void ensureMetadataColumns() throws SQLException {
        try (Connection connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            java.util.Set<String> columns = new java.util.HashSet<>();
            try (var result = connection.getMetaData().getColumns(connection.getCatalog(), null, "data_backup", null)) {
                while (result.next()) columns.add(result.getString("COLUMN_NAME").toLowerCase(java.util.Locale.ROOT));
            }
            for (String column : java.util.List.of("checksum", "database_version")) {
                if (!columns.contains(column)) {
                    try {
                        statement.execute("ALTER TABLE data_backup ADD COLUMN " + column + " VARCHAR(64) DEFAULT NULL");
                    } catch (SQLException ex) {
                        // 另一应用实例可能已完成相同的兼容迁移。
                        if (ex.getErrorCode() != 1060) throw ex;
                    }
                }
            }
        }
    }

    private Path resolveBackupDir() throws IOException {
        Path directory = Path.of(backupDir);
        if (!directory.isAbsolute()) directory = Path.of(System.getProperty("user.dir")).resolve(directory);
        Files.createDirectories(directory);
        return directory.toRealPath();
    }

    private String databaseName() {
        try {
            java.net.URI uri = java.net.URI.create(jdbcUrl.substring("jdbc:".length()));
            String database = uri.getPath();
            if (database == null || database.length() < 2) throw new IllegalArgumentException();
            return database.substring(1);
        } catch (RuntimeException ex) {
            throw new BusinessException(500, "数据库连接配置无效");
        }
    }

    private void runDump(String database, Path output) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(dumpProgram, "--single-transaction", "--routines", "--triggers", "--no-create-db", "--default-character-set=utf8mb4", "--host=" + jdbcHost(), "--port=" + jdbcPort(), "--user=" + username, database);
        builder.redirectOutput(output.toFile());
        runClient(builder, "mysqldump");
    }

    private void runRestore(String database, Path file) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(mysqlProgram, "--default-character-set=utf8mb4", "--host=" + jdbcHost(), "--port=" + jdbcPort(), "--user=" + username, database);
        builder.redirectInput(file.toFile());
        builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        runClient(builder, "mysql restore");
    }

    private void createDatabase(String database) throws IOException, InterruptedException {
        if (!database.matches("elderly_care_e2e_[a-z0-9_]+")) throw new BusinessException(400, "恢复目标必须是隔离演练数据库");
        ProcessBuilder builder = new ProcessBuilder(mysqlProgram, "--default-character-set=utf8mb4", "--host=" + jdbcHost(), "--port=" + jdbcPort(), "--user=" + username, "-e", "CREATE DATABASE IF NOT EXISTS `" + database + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        runClient(builder, "mysql create");
    }

    private void runClient(ProcessBuilder builder, String operation) throws IOException, InterruptedException {
        setClientPassword(builder);
        builder.redirectError(ProcessBuilder.Redirect.DISCARD);
        Process process = builder.start();
        try {
            if (!process.waitFor(Math.max(1, timeoutSeconds), java.util.concurrent.TimeUnit.SECONDS)) {
                throw new IOException("数据库备份程序超时");
            }
            if (process.exitValue() != 0) {
                log.warn("backup_client operation={} exitCode={}", operation, process.exitValue());
                throw new IOException("数据库备份程序执行失败");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw ex;
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                process.onExit().join();
            }
        }
    }

    private void setClientPassword(ProcessBuilder builder) {
        if (password != null && !password.isEmpty()) builder.environment().put("MYSQL_PWD", password);
    }

    private String jdbcHost() {
        return jdbcUrl.replaceFirst("^jdbc:mysql://", "").split("[/:?]")[0];
    }

    private String jdbcPort() {
        String authority = jdbcUrl.replaceFirst("^jdbc:mysql://", "").split("/", 2)[0];
        String[] parts = authority.split(":", 2);
        return parts.length == 2 ? parts[1] : "3306";
    }

    private String sha256(Path file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (var input = Files.newInputStream(file)) {
            byte[] buffer = new byte[8192];
            for (int read; (read = input.read(buffer)) >= 0;) digest.update(buffer, 0, read);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private String databaseVersion() {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metadata = connection.getMetaData();
            return metadata.getDatabaseProductVersion();
        } catch (SQLException ex) {
            throw new BusinessException(500, "无法读取数据库版本");
        }
    }

    private String safeFailure(Exception ex) {
        if (ex instanceof BusinessException business) return business.getMessage();
        return "备份操作失败，请检查数据库连接与备份程序配置";
    }

    private void deleteQuietly(Path file) {
        try { Files.deleteIfExists(file); } catch (IOException ignored) { }
    }

    @Override
    public void downloadBackup(Long id, HttpServletResponse response) {
        DataBackup backup = getById(id);
        if (backup == null || !BackupStatusEnum.SUCCESS.getCode().equals(backup.getStatus())) throw new BusinessException(404, "备份记录不存在");
        try {
            Path file = Path.of(backup.getFilePath());
            validateBackup(backup, file);
            response.setContentType("application/sql");
            response.setHeader("Cache-Control","private, no-store");
            response.setContentLengthLong(Files.size(file));
            response.setHeader("Content-Disposition", "attachment;filename=" + backup.getFileName());
            Files.copy(file, response.getOutputStream());
        } catch (Exception ex) {
            throw new BusinessException(400, "备份文件校验失败");
        }
    }

    @Override
    public boolean restoreBackup(Long id) {
        String verification = baseMapper.verification(id);
        if (verification != null && !"SUCCESS".equals(verification)) {
            throw new BusinessException(409, "该自动备份尚未通过隔离恢复验证");
        }
        DataBackup backup = getById(id);
        if (backup == null || !BackupStatusEnum.SUCCESS.getCode().equals(backup.getStatus())) throw new BusinessException(400, "无效备份文件");
        try {
            Path file = Path.of(backup.getFilePath());
            validateBackup(backup, file);
            runRestore(databaseName(), file);
            audit(backup, "RESTORE", "SUCCESS");
            return true;
        } catch (BusinessException ex) {
            audit(backup, "RESTORE", "REJECTED");
            throw ex;
        } catch (Exception ex) {
            audit(backup, "RESTORE", "FAILED");
            throw new BusinessException(500, safeFailure(ex));
        }
    }

    private void validateBackup(DataBackup backup, Path file) throws Exception {
        Path root = resolveBackupDir();
        if (!Files.isRegularFile(file)) throw new BusinessException(400, "备份文件不存在");
        Path resolved = file.toRealPath();
        if (!resolved.startsWith(root) || !Files.isRegularFile(resolved) || Files.size(resolved) == 0) throw new BusinessException(400, "备份文件无效");
        if (backup.getChecksum() == null || !backup.getChecksum().equals(sha256(resolved))) throw new BusinessException(400, "备份文件校验失败");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean removeBackup(Long id) {
        if ("RUNNING".equals(baseMapper.verification(id))) {
            throw new BusinessException(409, "备份正在验证，暂时无法删除");
        }
        DataBackup backup = getById(id);
        if (backup == null) return false;
        try {
            Path file = Path.of(backup.getFilePath()).toAbsolutePath().normalize();
            Path root = resolveBackupDir();
            if (file.startsWith(root)) Files.deleteIfExists(file);
        } catch (IOException ex) {
            throw new BusinessException(500, "备份文件删除失败");
        }
        return removeById(id);
    }

    @Override
    public boolean restoreBackupToDatabase(Long id, String targetDatabase) {
        if (targetDatabase == null || !targetDatabase.matches("elderly_care_e2e_[a-z0-9_]+") || targetDatabase.equals(databaseName())) {
            audit(null, "RESTORE_ISOLATED", "REJECTED");
            throw new BusinessException(400, "恢复目标必须是隔离演练数据库");
        }
        DataBackup backup = getById(id);
        if (backup == null || !BackupStatusEnum.SUCCESS.getCode().equals(backup.getStatus())) throw new BusinessException(400, "无效备份文件");
        try {
            Path file = Path.of(backup.getFilePath());
            validateBackup(backup, file);
            createDatabase(targetDatabase);
            runRestore(targetDatabase, file);
            audit(backup, "RESTORE_ISOLATED", "SUCCESS");
            return true;
        } catch (BusinessException ex) {
            audit(backup, "RESTORE_ISOLATED", "REJECTED");
            throw ex;
        } catch (Exception ex) {
            audit(backup, "RESTORE_ISOLATED", "FAILED");
            throw new BusinessException(500, safeFailure(ex));
        }
    }

    private void audit(DataBackup backup, String action, String outcome) {
        log.info("backup_audit={}", new BackupAuditRecord(java.time.LocalDateTime.now(), backup == null ? null : backup.getId(), action, outcome, backup == null ? null : backup.getChecksum()));
    }
}
