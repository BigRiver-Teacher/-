package com.example.elderly.service;

import com.example.elderly.entity.MessageAttachment;
import org.springframework.web.multipart.MultipartFile;

public interface AttachmentStorageService {
    MessageAttachment store(MultipartFile file);
}
