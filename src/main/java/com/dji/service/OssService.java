package com.dji.service;

import com.dji.storage.MultipartUploadTarget;
import com.dji.storage.StorageService;
import com.dji.storage.StorageUploadTarget;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URL;
import java.util.List;
import java.util.Map;

/**
 * Compatibility facade for existing /api/oss clients. New business code must inject StorageService.
 */
@Service
@RequiredArgsConstructor
@Deprecated
public class OssService {
    private final StorageService storageService;

    public String upload(MultipartFile file) throws IOException { return storageService.upload(file); }
    public void delete(String urlOrObjectKey) { storageService.delete(urlOrObjectKey); }
    public boolean exists(String urlOrObjectKey) { return storageService.exists(urlOrObjectKey); }

    public PresignedUrlResult generatePresignedUrl(String originalFilename, String contentType) {
        StorageUploadTarget target = storageService.generatePresignedUpload(originalFilename, contentType);
        return new PresignedUrlResult(target.getUploadUrl(), target.getPublicUrl(), target.getObjectKey(), target.getRequiredHeaders());
    }

    public InitMultipartResult initiateMultipartUpload(String originalFilename, String contentType) {
        MultipartUploadTarget target = storageService.initiateMultipartUpload(originalFilename, contentType);
        return new InitMultipartResult(target.getUploadId(), target.getObjectKey(), target.getPublicUrl());
    }

    public URL generatePresignedPartUrl(String objectKey, String uploadId, int partNumber) {
        return storageService.generatePresignedPartUrl(objectKey, uploadId, partNumber);
    }

    public void completeMultipartUpload(String objectKey, String uploadId, List<Map<String, Object>> parts) {
        storageService.completeMultipartUpload(objectKey, uploadId, parts);
    }

    public void abortMultipartUpload(String objectKey, String uploadId) {
        storageService.abortMultipartUpload(objectKey, uploadId);
    }

    public static class PresignedUrlResult {
        private String uploadUrl;
        private String publicUrl;
        private String objectKey;
        private Map<String, String> requiredHeaders;
        public PresignedUrlResult() { }
        public PresignedUrlResult(String uploadUrl, String publicUrl, String objectKey, Map<String, String> requiredHeaders) {
            this.uploadUrl = uploadUrl; this.publicUrl = publicUrl; this.objectKey = objectKey; this.requiredHeaders = requiredHeaders;
        }
        public String getUploadUrl() { return uploadUrl; }
        public void setUploadUrl(String uploadUrl) { this.uploadUrl = uploadUrl; }
        public String getPublicUrl() { return publicUrl; }
        public void setPublicUrl(String publicUrl) { this.publicUrl = publicUrl; }
        public String getObjectKey() { return objectKey; }
        public void setObjectKey(String objectKey) { this.objectKey = objectKey; }
        public Map<String, String> getRequiredHeaders() { return requiredHeaders; }
        public void setRequiredHeaders(Map<String, String> requiredHeaders) { this.requiredHeaders = requiredHeaders; }
    }

    public static class InitMultipartResult {
        private String uploadId;
        private String objectKey;
        private String publicUrl;
        public InitMultipartResult() { }
        public InitMultipartResult(String uploadId, String objectKey, String publicUrl) {
            this.uploadId = uploadId; this.objectKey = objectKey; this.publicUrl = publicUrl;
        }
        public String getUploadId() { return uploadId; }
        public void setUploadId(String uploadId) { this.uploadId = uploadId; }
        public String getObjectKey() { return objectKey; }
        public void setObjectKey(String objectKey) { this.objectKey = objectKey; }
        public String getPublicUrl() { return publicUrl; }
        public void setPublicUrl(String publicUrl) { this.publicUrl = publicUrl; }
    }
}
