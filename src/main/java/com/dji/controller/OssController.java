package com.dji.controller;

import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.storage.MultipartUploadTarget;
import com.dji.storage.StorageService;
import com.dji.storage.StorageUploadTarget;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import io.swagger.annotations.ApiParam;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URL;
import java.util.List;
import java.util.Map;

@Api(tags = "文件存储")
@RestController
@RequestMapping({"/api/oss", "/api/storage"})
@RequiredArgsConstructor
public class OssController {

    private final StorageService storageService;

    @ApiOperation("文件上传（服务端中转）")
    // 不在 HandlerMapping 阶段限制 Content-Type，确保 JWT 拦截器先于 Multipart 参数解析执行；
    // 否则未登录的非 multipart 请求会绕过统一 401，提前落入 500 异常响应。
    @PostMapping("/upload")
    @RequiresPermission("oss:upload")
    public Result<Map<String, String>> upload(@RequestPart("file") MultipartFile file) throws IOException {
        String originalName = file.getOriginalFilename();
        String url = storageService.upload(file);
        Map<String, String> result = new java.util.HashMap<>();
        result.put("url", url);
        result.put("name", originalName != null ? originalName : url.substring(url.lastIndexOf('/') + 1));
        return Result.ok(result);
    }

    @ApiOperation("获取预签名直传URL（客户端直传对象存储）")
    @PostMapping("/presigned-url")
    @RequiresPermission("oss:upload")
    public Result<StorageUploadTarget> presignedUrl(
            @ApiParam("文件名（含扩展名）") @RequestParam String filename,
            @ApiParam("文件MIME类型，如 video/mp4") @RequestParam(defaultValue = "application/octet-stream") String contentType) {
        StorageUploadTarget result = storageService.generatePresignedUpload(filename, contentType);
        return Result.ok(result);
    }

    @ApiOperation("初始化分片上传")
    @PostMapping("/multipart/init")
    @RequiresPermission("oss:upload")
    public Result<MultipartUploadTarget> initMultipartUpload(
            @ApiParam("文件名（含扩展名）") @RequestParam String filename,
            @ApiParam("文件MIME类型") @RequestParam(defaultValue = "application/octet-stream") String contentType) {
        MultipartUploadTarget result = storageService.initiateMultipartUpload(filename, contentType);
        return Result.ok(result);
    }

    @ApiOperation("获取分片上传的预签名URL（客户端直传对象存储）")
    @GetMapping("/multipart/presigned-url")
    @RequiresPermission("oss:upload")
    public Result<Map<String, Object>> presignedPartUrl(
            @ApiParam("对象 Object Key") @RequestParam String objectKey,
            @ApiParam("uploadId") @RequestParam String uploadId,
            @ApiParam("分片编号，从1开始") @RequestParam int partNumber) {
        URL url = storageService.generatePresignedPartUrl(objectKey, uploadId, partNumber);
        Map<String, Object> result = new java.util.HashMap<>();
        result.put("uploadUrl", url.toString());
        result.put("partNumber", partNumber);
        return Result.ok(result);
    }

    @ApiOperation("完成分片上传")
    @PostMapping("/multipart/complete")
    @RequiresPermission("oss:upload")
    public Result<Void> completeMultipartUpload(@RequestBody Map<String, Object> body) {
        String objectKey = (String) body.get("objectKey");
        String uploadId = (String) body.get("uploadId");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> parts = (List<Map<String, Object>>) body.get("parts");
        storageService.completeMultipartUpload(objectKey, uploadId, parts);
        return Result.ok();
    }

    @ApiOperation("中止分片上传")
    @PostMapping("/multipart/abort")
    @RequiresPermission("oss:upload")
    public Result<Void> abortMultipartUpload(
            @ApiParam("对象 Object Key") @RequestParam String objectKey,
            @ApiParam("uploadId") @RequestParam String uploadId) {
        storageService.abortMultipartUpload(objectKey, uploadId);
        return Result.ok();
    }

    @ApiOperation("检查文件是否存在")
    @GetMapping("/exists")
    @RequiresPermission("oss:list")
    public Result<Map<String, Object>> exists(@RequestParam String objectKey) {
        Map<String, Object> result = new java.util.HashMap<>();
        result.put("objectKey", objectKey);
        result.put("exists", storageService.exists(objectKey));
        result.put("provider", storageService.provider());
        return Result.ok(result);
    }

    @ApiOperation("删除文件")
    @PostMapping("/delete")
    @RequiresPermission("oss:delete")
    public Result<Void> delete(@RequestBody Map<String, String> body) {
        storageService.delete(body.get("url"));
        return Result.ok();
    }
}
