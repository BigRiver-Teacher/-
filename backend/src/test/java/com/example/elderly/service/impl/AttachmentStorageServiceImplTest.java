package com.example.elderly.service.impl;

import com.example.elderly.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AttachmentStorageServiceImplTest {
    @TempDir
    Path tempDirectory;

    @Test
    void acceptsMatchingPdfAndStoresUnderConfiguredUploadDirectory() {
        AttachmentStorageServiceImpl service = new AttachmentStorageServiceImpl();
        org.springframework.test.util.ReflectionTestUtils.setField(service, "uploadDir", tempDirectory.toString());
        MockMultipartFile file = new MockMultipartFile(
                "file", "folder/report.pdf", "application/pdf", "%PDF-1.7 body".getBytes());

        var attachment = service.store(file);

        assertThat(attachment.getFileName()).isEqualTo("report.pdf");
        assertThat(attachment.getFilePath()).startsWith("uploads/attachments/").endsWith(".pdf");
        assertThat(tempDirectory.resolve("attachments").resolve(attachment.getFilePath().substring(
                "uploads/attachments/".length()))).exists();
    }

    @Test
    void rejectsFakeFileHeaderAndUnsupportedExtension() {
        AttachmentStorageServiceImpl service = new AttachmentStorageServiceImpl();
        org.springframework.test.util.ReflectionTestUtils.setField(service, "uploadDir", tempDirectory.toString());
        MockMultipartFile fakePdf = new MockMultipartFile("file", "report.pdf", "application/pdf", "not pdf".getBytes());
        MockMultipartFile executable = new MockMultipartFile("file", "payload.exe", "application/octet-stream", "MZ".getBytes());

        assertThatThrownBy(() -> service.store(fakePdf))
                .isInstanceOf(BusinessException.class).hasMessageContaining("文件内容与扩展名不匹配");
        assertThatThrownBy(() -> service.store(executable))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不支持的附件类型");
    }
}
