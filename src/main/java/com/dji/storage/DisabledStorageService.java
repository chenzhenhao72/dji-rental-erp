package com.dji.storage;

import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URL;
import java.util.List;
import java.util.Map;

@org.springframework.stereotype.Service
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "storage.provider", havingValue = "disabled")
public class DisabledStorageService implements StorageService {
    @Override
    public String upload(MultipartFile file) throws IOException {
        throw new IllegalStateException("请先配置对象存储");
    }
    @Override
    public void delete(String urlOrObjectKey) {
        throw new IllegalStateException("请先配置对象存储");
    }
    @Override
    public boolean exists(String urlOrObjectKey) {
        throw new IllegalStateException("请先配置对象存储");
    }
    @Override
    public String publicUrl(String objectKey) {
        throw new IllegalStateException("请先配置对象存储");
    }
    @Override
    public StorageUploadTarget generatePresignedUpload(String originalFilename, String contentType) {
        throw new IllegalStateException("请先配置对象存储");
    }
    @Override
    public MultipartUploadTarget initiateMultipartUpload(String originalFilename, String contentType) {
        throw new IllegalStateException("请先配置对象存储");
    }
    @Override
    public URL generatePresignedPartUrl(String objectKey, String uploadId, int partNumber) {
        throw new IllegalStateException("请先配置对象存储");
    }
    @Override
    public void completeMultipartUpload(String objectKey, String uploadId, List<Map<String, Object>> parts) {
        throw new IllegalStateException("请先配置对象存储");
    }
    @Override
    public void abortMultipartUpload(String objectKey, String uploadId) {
        throw new IllegalStateException("请先配置对象存储");
    }
    @Override
    public String provider() {
        return "disabled";
    }
}
