package com.example.elderly.service;

import com.example.elderly.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.*;
import org.springframework.web.multipart.MultipartFile;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import javax.imageio.ImageIO;

/** Call only after checking the parent record's scope, inside its write transaction. */
@Slf4j
@Service
public class PrivateFiles {
    private final Path root;
    public PrivateFiles(@Value("${app.private-dir:private-files}") String dir,
                        @Value("${app.upload.dir:uploads}") String publicDir) {
        root = Path.of(dir).toAbsolutePath().normalize();
        if (root.startsWith(Path.of(publicDir).toAbsolutePath().normalize()))
            throw new IllegalArgumentException("私有附件不能放在公开上传目录下");
    }
    public record Stored(String key, String name, String type) {}

    public Stored store(String folder, MultipartFile file, boolean imagesOnly) {
        if (file == null || file.isEmpty() || file.getSize() > 10485760)
            throw new BusinessException(400, "附件不能为空且不能超过10MB");
        String name = Objects.toString(file.getOriginalFilename(), "").replace('\\','/');
        name = name.substring(name.lastIndexOf('/') + 1);
        if (name.isBlank() || name.length() > 255) throw new BusinessException(400, "文件名无效");
        try {
            byte[] bytes = file.getBytes();
            String type = contentType(bytes, imagesOnly);
            String key = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            Path target = root.resolve(folder).resolve(key);
            Files.createDirectories(target.getParent());
            if (!Files.exists(target)) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    public void afterCompletion(int status) {
                        if (status == STATUS_ROLLED_BACK) remove(target);
                    }
                });
                Files.write(target, bytes, StandardOpenOption.CREATE_NEW);
            }
            return new Stored(key, name, type);
        } catch (IOException | NoSuchAlgorithmException ex) {
            throw new BusinessException(500, "保存附件失败", ex);
        }
    }

    private static String contentType(byte[] data, boolean imagesOnly) throws IOException {
        if (!imagesOnly && data.length > 5 && new String(data, 0, 5, java.nio.charset.StandardCharsets.US_ASCII).equals("%PDF-"))
            return "application/pdf";
        try (var input = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
            var readers = ImageIO.getImageReaders(input);
            if (readers.hasNext()) {
                var reader = readers.next();
                try {
                    reader.setInput(input);
                    String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                    if (Set.of("jpeg", "png").contains(format) && (long)reader.getWidth(0) * reader.getHeight(0) <= 25000000
                            && reader.read(0) != null) return "image/" + format;
                } finally { reader.dispose(); }
            }
        } catch (IOException ex) { throw new BusinessException(400, "图片无法解码", ex); }
        throw new BusinessException(400, imagesOnly ? "仅支持有效的 JPEG、PNG 图片" : "仅支持 JPEG、PNG 图片或 PDF");
    }

    public ResponseEntity<byte[]> read(String folder, String key, String type) {
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Disposition", type.startsWith("image/") ? "inline" : "attachment")
                .contentType(MediaType.parseMediaType(type)).body(Files.readAllBytes(root.resolve(folder).resolve(key)));
        } catch (IOException e) { throw new BusinessException(404, "附件不存在", e); }
    }

    public void removeAfterCommit(String folder, String key) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            public void afterCommit() { remove(root.resolve(folder).resolve(key)); }
        });
    }
    private void remove(Path file) {
        try { Files.deleteIfExists(file); }
        catch (IOException e) { log.error("清理私有附件失败 {}", file, e); }
    }
}
