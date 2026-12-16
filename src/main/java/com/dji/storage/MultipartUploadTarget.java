package com.dji.storage;

public class MultipartUploadTarget {
    private String uploadId;
    private String objectKey;
    private String publicUrl;

    public MultipartUploadTarget() { }
    public MultipartUploadTarget(String uploadId, String objectKey, String publicUrl) {
        this.uploadId = uploadId;
        this.objectKey = objectKey;
        this.publicUrl = publicUrl;
    }
    public String getUploadId() { return uploadId; }
    public void setUploadId(String uploadId) { this.uploadId = uploadId; }
    public String getObjectKey() { return objectKey; }
    public void setObjectKey(String objectKey) { this.objectKey = objectKey; }
    public String getPublicUrl() { return publicUrl; }
    public void setPublicUrl(String publicUrl) { this.publicUrl = publicUrl; }
}
