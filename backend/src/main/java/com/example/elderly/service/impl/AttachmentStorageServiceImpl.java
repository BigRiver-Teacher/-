package com.example.elderly.service.impl;

import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.entity.MessageAttachment;
import com.example.elderly.service.AttachmentStorageService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Service
public class AttachmentStorageServiceImpl implements AttachmentStorageService {
    private static final long MAX_ATTACHMENT_SIZE = 10 * 1024 * 1024L;
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            "jpg", "jpeg", "png", "gif", "bmp", "webp", "pdf", "doc", "docx");

    @Value("${app.upload.dir:uploads}")
    private String uploadDir;

    @Override
    public MessageAttachment store(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(400, "上传文件不能为空");
        }
        if (file.getSize() > MAX_ATTACHMENT_SIZE) {
            throw new BusinessException(400, "附件不能超过 10MB");
        }
        String rawName = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().replace('\\', '/');
        String originalName = rawName.substring(rawName.lastIndexOf('/') + 1).trim();
        if (originalName.isEmpty()) originalName = "file";

        String extension = extensionOf(originalName);
        if (!ALLOWED_EXTENSIONS.contains(extension)) {
            throw new BusinessException(400, "不支持的附件类型，仅允许图片或 pdf/doc/docx");
        }
        if (!matchesMagic(file, extension)) {
            throw new BusinessException(400, "文件内容与扩展名不匹配，请重新选择");
        }

        File base = new File(uploadDir);
        if (!base.isAbsolute()) base = new File(System.getProperty("user.dir"), uploadDir);
        File directory = new File(base, "attachments");
        if (!directory.exists() && !directory.mkdirs()) {
            throw new BusinessException(500, "附件目录创建失败");
        }
        String savedName = UUID.randomUUID().toString().replace("-", "") + "." + extension;
        try {
            file.transferTo(new File(directory, savedName));
        } catch (Exception exception) {
            throw new BusinessException(500, "文件保存失败");
        }

        MessageAttachment attachment = new MessageAttachment();
        attachment.setFileName(originalName);
        attachment.setFileType(file.getContentType());
        attachment.setFilePath("uploads/attachments/" + savedName);
        attachment.setFileSize(file.getSize());
        return attachment;
    }

    private static String extensionOf(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static boolean matchesMagic(MultipartFile file, String extension) {
        byte[] header;
        try (InputStream input = file.getInputStream()) {
            header = input.readNBytes(16);
        } catch (IOException exception) {
            return false;
        }
        return switch (extension) {
            case "jpg", "jpeg" -> startsWithAt(header, 0, 0xFF, 0xD8, 0xFF);
            case "png" -> startsWithAt(header, 0, 0x89, 0x50, 0x4E, 0x47);
            case "gif" -> startsWithAt(header, 0, 0x47, 0x49, 0x46, 0x38);
            case "bmp" -> startsWithAt(header, 0, 0x42, 0x4D);
            case "webp" -> startsWithAt(header, 0, 0x52, 0x49, 0x46, 0x46)
                    && startsWithAt(header, 8, 0x57, 0x45, 0x42, 0x50);
            case "pdf" -> startsWithAt(header, 0, 0x25, 0x50, 0x44, 0x46);
            case "doc" -> startsWithAt(header, 0, 0xD0, 0xCF, 0x11, 0xE0);
            case "docx" -> startsWithAt(header, 0, 0x50, 0x4B, 0x03, 0x04);
            default -> false;
        };
    }

    private static boolean startsWithAt(byte[] data, int offset, int... expected) {
        if (data.length < offset + expected.length) return false;
        for (int index = 0; index < expected.length; index++) {
            if ((data[offset + index] & 0xFF) != expected[index]) return false;
        }
        return true;
    }
}
