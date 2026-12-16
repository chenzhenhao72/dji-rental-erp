package com.dji.storage;

import com.dji.config.R2Properties;
import com.dji.config.StorageProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.AbortMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompleteMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompletedMultipartUpload;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.UploadPartRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedUploadPartRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.UploadPartPresignRequest;

import java.io.IOException;
import java.net.URL;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@ConditionalOnProperty(prefix = "storage", name = "provider", havingValue = "r2", matchIfMissing = true)
public class R2StorageService implements StorageService {
    private static final Duration PRESIGNED_URL_EXPIRATION = Duration.ofHours(1);
    private static final Duration MULTIPART_PART_EXPIRATION = Duration.ofHours(2);

    private final S3Client client;
    private final S3Presigner presigner;
    private final R2Properties properties;
    private final StorageProperties storageProperties;
    private final StorageObjectKeyGenerator keyGenerator;

    public R2StorageService(@Lazy S3Client client, @Lazy S3Presigner presigner, R2Properties properties,
                            StorageProperties storageProperties, StorageObjectKeyGenerator keyGenerator) {
        this.client = client;
        this.presigner = presigner;
        this.properties = properties;
        this.storageProperties = storageProperties;
        this.keyGenerator = keyGenerator;
    }

    @Override
    public String upload(MultipartFile file) throws IOException {
        String key = keyGenerator.generate(file.getOriginalFilename());
        PutObjectRequest request = putRequest(key, file.getContentType());
        try (java.io.InputStream input = file.getInputStream()) {
            client.putObject(request, RequestBody.fromInputStream(input, file.getSize()));
        }
        return publicUrl(key);
    }

    @Override
    public void delete(String urlOrObjectKey) {
        client.deleteObject(DeleteObjectRequest.builder().bucket(properties.getBucket())
                .key(urlBuilder().objectKey(urlOrObjectKey)).build());
    }

    @Override
    public boolean exists(String urlOrObjectKey) {
        try {
            client.headObject(HeadObjectRequest.builder().bucket(properties.getBucket())
                    .key(urlBuilder().objectKey(urlOrObjectKey)).build());
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return false;
            }
            throw e;
        }
    }

    @Override
    public String publicUrl(String objectKey) { return urlBuilder().publicUrl(objectKey); }

    @Override
    public StorageUploadTarget generatePresignedUpload(String originalFilename, String contentType) {
        String key = keyGenerator.generate(originalFilename);
        PutObjectRequest request = putRequest(key, contentType);
        PresignedPutObjectRequest signed = presigner.presignPutObject(PutObjectPresignRequest.builder()
                .signatureDuration(PRESIGNED_URL_EXPIRATION).putObjectRequest(request).build());
        return new StorageUploadTarget(signed.url().toString(), publicUrl(key), key, requiredHeaders(contentType));
    }

    @Override
    public MultipartUploadTarget initiateMultipartUpload(String originalFilename, String contentType) {
        String key = keyGenerator.generate(originalFilename);
        String uploadId = client.createMultipartUpload(CreateMultipartUploadRequest.builder()
                .bucket(properties.getBucket()).key(key).contentType(normalizeContentType(contentType))
                .cacheControl(cacheControl()).build()).uploadId();
        return new MultipartUploadTarget(uploadId, key, publicUrl(key));
    }

    @Override
    public URL generatePresignedPartUrl(String objectKey, String uploadId, int partNumber) {
        UploadPartRequest request = UploadPartRequest.builder().bucket(properties.getBucket())
                .key(urlBuilder().objectKey(objectKey)).uploadId(uploadId).partNumber(partNumber).build();
        PresignedUploadPartRequest signed = presigner.presignUploadPart(UploadPartPresignRequest.builder()
                .signatureDuration(MULTIPART_PART_EXPIRATION).uploadPartRequest(request).build());
        return signed.url();
    }

    @Override
    public void completeMultipartUpload(String objectKey, String uploadId, List<Map<String, Object>> parts) {
        List<CompletedPart> completed = new ArrayList<>();
        for (Map<String, Object> part : parts) {
            completed.add(CompletedPart.builder().partNumber(((Number) part.get("partNumber")).intValue())
                    .eTag((String) part.get("eTag")).build());
        }
        completed.sort(Comparator.comparingInt(CompletedPart::partNumber));
        client.completeMultipartUpload(CompleteMultipartUploadRequest.builder().bucket(properties.getBucket())
                .key(urlBuilder().objectKey(objectKey)).uploadId(uploadId)
                .multipartUpload(CompletedMultipartUpload.builder().parts(completed).build()).build());
    }

    @Override
    public void abortMultipartUpload(String objectKey, String uploadId) {
        client.abortMultipartUpload(AbortMultipartUploadRequest.builder().bucket(properties.getBucket())
                .key(urlBuilder().objectKey(objectKey)).uploadId(uploadId).build());
    }

    @Override
    public String provider() { return "r2"; }

    private StorageUrlBuilder urlBuilder() {
        return new StorageUrlBuilder(properties.getPublicBaseUrl());
    }

    private PutObjectRequest putRequest(String key, String contentType) {
        return PutObjectRequest.builder().bucket(properties.getBucket()).key(key)
                .contentType(normalizeContentType(contentType)).cacheControl(cacheControl()).build();
    }

    private Map<String, String> requiredHeaders(String contentType) {
        Map<String, String> headers = new HashMap<>();
        headers.put("Content-Type", normalizeContentType(contentType));
        if (cacheControl() != null) {
            headers.put("Cache-Control", cacheControl());
        }
        return headers;
    }

    private String cacheControl() {
        String value = storageProperties.getDefaultCacheControl();
        return value == null || value.trim().isEmpty() ? null : value;
    }
    private String normalizeContentType(String value) {
        return value == null || value.trim().isEmpty() ? "application/octet-stream" : value;
    }
}
