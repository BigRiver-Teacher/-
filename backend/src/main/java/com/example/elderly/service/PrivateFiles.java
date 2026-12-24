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
        return store(folder, file, imagesOnly, false);
    }

    public Stored storeCommunity(long record, MultipartFile file) {
        return store("community/" + record, file, false, true);
    }

    public Stored storeIntervention(long record, MultipartFile file) {
        return store("intervention/" + record, file, false, true);
    }

    private Stored store(String folder, MultipartFile file, boolean imagesOnly, boolean community) {
        if (file == null || file.isEmpty() || file.getSize() > 10485760)
            throw new BusinessException(400, "附件不能为空且不能超过10MB");
        String name = Objects.toString(file.getOriginalFilename(), "").replace('\\','/');
        name = name.substring(name.lastIndexOf('/') + 1);
        if (name.isBlank() || name.length() > 255 || name.chars().anyMatch(Character::isISOControl)) throw new BusinessException(400, "文件名无效");
        try {
            byte[] bytes = file.getBytes();
            String type = community && isMp4(bytes) ? "video/mp4" : contentType(bytes, imagesOnly);
            if (community && (name.lastIndexOf('.') <= 0 || !type.equals(communityType(name))
                    || (file.getContentType() != null && !"application/octet-stream".equals(file.getContentType())
                    && !type.equalsIgnoreCase(file.getContentType()))))
                throw new BusinessException(400, "文件内容与扩展名不匹配");
            if (folder.startsWith("intervention/") || folder.startsWith("medical/")) validateDocument(type, bytes);
            return storeBytes(folder,bytes,name,type);
        } catch (IOException ex) { throw new BusinessException(500,"读取附件失败",ex); }
    }

    public Stored storeBytes(String folder,byte[] bytes,String name,String type){
        try {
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

    public static String communityType(String name) {
        return switch (name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT)) {
            case "jpg", "jpeg" -> "image/jpeg";
            case "png" -> "image/png";
            case "pdf" -> "application/pdf";
            case "mp4" -> "video/mp4";
            default -> throw new BusinessException(400, "仅支持 JPEG、PNG、PDF 和 MP4");
        };
    }

    private static void validateDocument(String type, byte[] bytes) {
        if ("application/pdf".equals(type)) {
            try (var doc = org.apache.pdfbox.Loader.loadPDF(bytes)) {
                if (doc.getNumberOfPages() < 1 || doc.getPage(0) == null) throw new IOException();
            } catch (IOException | RuntimeException invalid) {
                throw new BusinessException(400, "PDF 无有效页面、已加密或无法读取");
            }
        }
        if ("video/mp4".equals(type)) {
            var data = java.nio.ByteBuffer.wrap(bytes);
            if (!hasBox(data, 0, data.limit(), "mdat") || !hasBox(data, 0, data.limit(), "moov/trak/mdia/hdlr"))
                throw new BusinessException(400, "MP4 缺少有效的视频轨道或媒体数据");
        }
    }

    // Check ISO BMFF box boundaries, allowing extended sizes and a final box to EOF.
    private static boolean hasBox(java.nio.ByteBuffer data, int offset, int end, String path) {
        int type = java.nio.ByteBuffer.wrap(path.getBytes(java.nio.charset.StandardCharsets.US_ASCII)).getInt();
        while (end - offset >= 8) {
            long size = Integer.toUnsignedLong(data.getInt(offset));
            int header = size == 1 ? 16 : 8;
            if (end - offset < header) return false;
            if (size == 1) size = data.getLong(offset + 8);
            else if (size == 0) size = end - offset;
            if (size < header || size > end - offset) return false;
            if (data.getInt(offset + 4) == type) {
                int body = offset + header;
                if (path.length() > 4) {
                    if (hasBox(data, body, offset + (int)size, path.substring(5))) return true;
                } else if (path.equals("mdat")) {
                    if (size > header) return true;
                } else if (size >= header + 12 && data.getInt(body + 8) == 0x76696465) return true; // vide
            }
            offset += (int)size;
        }
        return false;
    }

    private static boolean isMp4(byte[] bytes) {
        if (bytes.length < 24) return false;
        var header = java.nio.ByteBuffer.wrap(bytes);
        int size = header.getInt();
        return size >= 16 && size <= bytes.length && header.getInt() == 0x66747970
                && Set.of("isom", "iso2", "mp41", "mp42", "avc1", "M4V ").contains(
                new String(bytes, 8, 4, java.nio.charset.StandardCharsets.US_ASCII));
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
