package com.dji.storage;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public class StorageUploadTarget {
    private String uploadUrl;
    private String publicUrl;
    private String objectKey;
    private Map<String, String> requiredHeaders = new LinkedHashMap<>();

    public StorageUploadTarget() { }
    public StorageUploadTarget(String uploadUrl, String publicUrl, String objectKey, Map<String, String> requiredHeaders) {
        this.uploadUrl = uploadUrl;
        this.publicUrl = publicUrl;
        this.objectKey = objectKey;
        this.requiredHeaders = requiredHeaders == null ? Collections.emptyMap() : new LinkedHashMap<>(requiredHeaders);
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
