package com.dji.storage;

import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URL;
import java.util.List;
import java.util.Map;

public interface StorageService {
    String upload(MultipartFile file) throws IOException;
    void delete(String urlOrObjectKey);
    boolean exists(String urlOrObjectKey);
    String publicUrl(String objectKey);
    StorageUploadTarget generatePresignedUpload(String originalFilename, String contentType);
    MultipartUploadTarget initiateMultipartUpload(String originalFilename, String contentType);
    URL generatePresignedPartUrl(String objectKey, String uploadId, int partNumber);
    void completeMultipartUpload(String objectKey, String uploadId, List<Map<String, Object>> parts);
    void abortMultipartUpload(String objectKey, String uploadId);
    String provider();
}
