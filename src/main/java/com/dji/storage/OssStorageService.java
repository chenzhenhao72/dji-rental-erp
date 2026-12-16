package com.dji.storage;

import com.aliyun.oss.OSS;
import com.aliyun.oss.HttpMethod;
import com.aliyun.oss.model.AbortMultipartUploadRequest;
import com.aliyun.oss.model.CompleteMultipartUploadRequest;
import com.aliyun.oss.model.GeneratePresignedUrlRequest;
import com.aliyun.oss.model.InitiateMultipartUploadRequest;
import com.aliyun.oss.model.InitiateMultipartUploadResult;
import com.aliyun.oss.model.ObjectMetadata;
import com.aliyun.oss.model.PartETag;
import com.dji.config.OssProperties;
import com.dji.config.StorageProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@ConditionalOnProperty(prefix = "storage", name = "provider", havingValue = "oss")
public class OssStorageService implements StorageService {
    private static final long PRESIGNED_URL_EXPIRATION_MS = 3600_000L;
    private static final long MULTIPART_PART_EXPIRATION_MS = 7200_000L;

    private final OSS client;
    private final OssProperties properties;
    private final StorageProperties storageProperties;
    private final StorageObjectKeyGenerator keyGenerator;
    private final StorageUrlBuilder urlBuilder;

    public OssStorageService(OSS client, OssProperties properties, StorageProperties storageProperties,
                             StorageObjectKeyGenerator keyGenerator) {
        this.client = client;
        this.properties = properties;
        this.storageProperties = storageProperties;
        this.keyGenerator = keyGenerator;
        this.urlBuilder = new StorageUrlBuilder(properties.getPublicBaseUrl());
    }

    @Override
    public String upload(MultipartFile file) throws IOException {
        String key = keyGenerator.generate(file.getOriginalFilename());
        ObjectMetadata metadata = metadata(file.getContentType());
        try (java.io.InputStream input = file.getInputStream()) {
            client.putObject(properties.getBucket(), key, input, metadata);
        }
        return publicUrl(key);
    }

    @Override
    public void delete(String urlOrObjectKey) {
        client.deleteObject(properties.getBucket(), urlBuilder.objectKey(urlOrObjectKey));
    }

    @Override
    public boolean exists(String urlOrObjectKey) {
        return client.doesObjectExist(properties.getBucket(), urlBuilder.objectKey(urlOrObjectKey));
    }

    @Override
    public String publicUrl(String objectKey) { return urlBuilder.publicUrl(objectKey); }

    @Override
    public StorageUploadTarget generatePresignedUpload(String originalFilename, String contentType) {
        String key = keyGenerator.generate(originalFilename);
        GeneratePresignedUrlRequest request = new GeneratePresignedUrlRequest(properties.getBucket(), key, HttpMethod.PUT);
        request.setExpiration(new Date(System.currentTimeMillis() + PRESIGNED_URL_EXPIRATION_MS));
        request.setContentType(normalizeContentType(contentType));
        URL url = client.generatePresignedUrl(request);
        return new StorageUploadTarget(url.toString(), publicUrl(key), key, requiredHeaders(contentType));
    }

    @Override
    public MultipartUploadTarget initiateMultipartUpload(String originalFilename, String contentType) {
        String key = keyGenerator.generate(originalFilename);
        InitiateMultipartUploadRequest request = new InitiateMultipartUploadRequest(properties.getBucket(), key);
        request.setObjectMetadata(metadata(contentType));
        InitiateMultipartUploadResult result = client.initiateMultipartUpload(request);
        return new MultipartUploadTarget(result.getUploadId(), key, publicUrl(key));
    }

    @Override
    public URL generatePresignedPartUrl(String objectKey, String uploadId, int partNumber) {
        GeneratePresignedUrlRequest request = new GeneratePresignedUrlRequest(properties.getBucket(),
                urlBuilder.objectKey(objectKey), HttpMethod.PUT);
        request.setExpiration(new Date(System.currentTimeMillis() + MULTIPART_PART_EXPIRATION_MS));
        request.addQueryParameter("uploadId", uploadId);
        request.addQueryParameter("partNumber", String.valueOf(partNumber));
        return client.generatePresignedUrl(request);
    }

    @Override
    public void completeMultipartUpload(String objectKey, String uploadId, List<Map<String, Object>> parts) {
        List<PartETag> tags = new ArrayList<>();
        for (Map<String, Object> part : parts) {
            tags.add(new PartETag(((Number) part.get("partNumber")).intValue(), (String) part.get("eTag")));
        }
        tags.sort(Comparator.comparingInt(PartETag::getPartNumber));
        client.completeMultipartUpload(new CompleteMultipartUploadRequest(properties.getBucket(),
                urlBuilder.objectKey(objectKey), uploadId, tags));
    }

    @Override
    public void abortMultipartUpload(String objectKey, String uploadId) {
        client.abortMultipartUpload(new AbortMultipartUploadRequest(properties.getBucket(),
                urlBuilder.objectKey(objectKey), uploadId));
    }

    @Override
    public String provider() { return "oss"; }

    private ObjectMetadata metadata(String contentType) {
        ObjectMetadata metadata = new ObjectMetadata();
        metadata.setContentType(normalizeContentType(contentType));
        if (hasText(storageProperties.getDefaultCacheControl())) {
            metadata.setCacheControl(storageProperties.getDefaultCacheControl());
        }
        return metadata;
    }

    private Map<String, String> requiredHeaders(String contentType) {
        Map<String, String> headers = new HashMap<>();
        headers.put("Content-Type", normalizeContentType(contentType));
        return headers;
    }

    private String normalizeContentType(String value) { return hasText(value) ? value : "application/octet-stream"; }
    private boolean hasText(String value) { return value != null && !value.trim().isEmpty(); }
}
