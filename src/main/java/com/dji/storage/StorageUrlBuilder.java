package com.dji.storage;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;

/** Builds stable public URLs while preserving the raw object key. */
public class StorageUrlBuilder {

    private final String publicBaseUrl;

    public StorageUrlBuilder(String publicBaseUrl) {
        if (publicBaseUrl == null || publicBaseUrl.trim().isEmpty()) {
            throw new IllegalArgumentException("publicBaseUrl is required");
        }
        this.publicBaseUrl = trimTrailingSlash(publicBaseUrl.trim());
    }

    public String publicUrl(String objectKey) {
        String rawKey = requireKey(objectKey);
        String[] segments = rawKey.split("/", -1);
        StringBuilder encoded = new StringBuilder();
        for (int i = 0; i < segments.length; i++) {
            if (i > 0) {
                encoded.append('/');
            }
            encoded.append(encodeSegment(segments[i]));
        }
        return publicBaseUrl + "/" + encoded;
    }

    public String objectKey(String value) {
        String raw = requireKey(value);
        if (!raw.startsWith("http://") && !raw.startsWith("https://")) {
            return raw;
        }
        String encodedPrefix = publicBaseUrl + "/";
        if (!raw.startsWith(encodedPrefix)) {
            throw new IllegalArgumentException("URL is outside configured storage public base");
        }
        String encodedKey = raw.substring(encodedPrefix.length());
        String[] segments = encodedKey.split("/", -1);
        StringBuilder key = new StringBuilder();
        for (int i = 0; i < segments.length; i++) {
            if (i > 0) {
                key.append('/');
            }
            key.append(decodeSegment(segments[i]));
        }
        return requireKey(key.toString());
    }

    private String requireKey(String key) {
        if (key == null || key.trim().isEmpty()) {
            throw new IllegalArgumentException("object key is required");
        }
        String value = key.trim();
        if (value.startsWith("/") || value.contains("../") || value.equals("..")) {
            throw new IllegalArgumentException("invalid object key");
        }
        return value;
    }

    private String trimTrailingSlash(String value) {
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    private String encodeSegment(String segment) {
        try {
            return URLEncoder.encode(segment, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private String decodeSegment(String segment) {
        try {
            return URLDecoder.decode(segment, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
