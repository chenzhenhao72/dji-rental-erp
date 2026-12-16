package com.dji.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.EnumSet;
import java.util.Set;
import java.util.TreeSet;

/** Durable, atomically-replaced server mirror of the Agent-owned excluded item IDs. */
@Component
public class XianyuRentalOrderExclusionStore {
    private final Path file;
    private final ObjectMapper mapper;
    private volatile Snapshot snapshot = Snapshot.empty();

    @Autowired
    public XianyuRentalOrderExclusionStore(
            @Value("${xianyu.order-sync.exclusions-file:./data/xianyu-order-sync-exclusions.json}") String file,
            ObjectMapper mapper) {
        this(java.nio.file.Paths.get(file), mapper);
    }

    public XianyuRentalOrderExclusionStore(Path file, ObjectMapper mapper) {
        this.file = file.toAbsolutePath().normalize();
        this.mapper = mapper;
        loadExistingSnapshot();
    }

    public synchronized void replaceItemIds(Collection<?> requested, String requestedRevision) {
        List<String> canonical = canonicalize(requested);
        String calculatedRevision = revisionForCanonical(canonical);
        if (requestedRevision == null || !calculatedRevision.equals(requestedRevision.trim())) {
            throw new IllegalArgumentException("exclusion_revision_mismatch");
        }
        persistAtomically(canonical, calculatedRevision);
        snapshot = new Snapshot(canonical, calculatedRevision);
    }

    public boolean isExcluded(String itemId) {
        return itemId != null && snapshot.itemIdSet.contains(itemId);
    }

    public List<String> excludedItemIds() {
        return snapshot.itemIds;
    }

    public String revision() {
        return snapshot.revision;
    }

    public static String revisionFor(Collection<?> itemIds) {
        return revisionForCanonical(canonicalize(itemIds));
    }

    private void loadExistingSnapshot() {
        if (!Files.exists(file)) return;
        try {
            JsonNode root = mapper.readTree(file.toFile());
            if (root == null || !root.isObject() || !root.has("itemIds") || !root.get("itemIds").isArray()) {
                throw new IllegalStateException("闲鱼商品排除镜像格式无效，拒绝清空旧配置");
            }
            List<String> loaded = canonicalizeNode(root.get("itemIds"));
            String loadedRevision = root.path("revision").asText("");
            if (!revisionForCanonical(loaded).equals(loadedRevision)) {
                throw new IllegalStateException("闲鱼商品排除镜像版本不匹配，拒绝清空旧配置");
            }
            snapshot = new Snapshot(loaded, loadedRevision);
        } catch (IOException e) {
            throw new IllegalStateException("读取闲鱼商品排除镜像失败，拒绝清空旧配置", e);
        }
    }

    private void persistAtomically(List<String> canonical, String currentRevision) {
        Path parent = file.getParent();
        Path temp = null;
        try {
            if (parent != null) Files.createDirectories(parent);
            temp = Files.createTempFile(parent, file.getFileName().toString(), ".tmp");
            Map<String, Object> snapshot = new LinkedHashMap<String, Object>();
            snapshot.put("revision", currentRevision);
            snapshot.put("itemIds", canonical);
            snapshot.put("updatedAt", Instant.now().toString());
            Files.write(temp, mapper.writeValueAsBytes(snapshot));
            try {
                Files.setPosixFilePermissions(temp, EnumSet.of(
                        PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
            } catch (UnsupportedOperationException ignored) {
                // The application data directory may be on a non-POSIX filesystem.
            }
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            deleteTemp(temp);
            throw new IllegalStateException("文件系统不支持原子保存闲鱼商品排除镜像", e);
        } catch (Exception e) {
            deleteTemp(temp);
            if (e instanceof IllegalStateException) throw (IllegalStateException) e;
            throw new IllegalStateException("保存闲鱼商品排除镜像失败，保留原配置", e);
        }
    }

    private static void deleteTemp(Path temp) {
        if (temp == null) return;
        try { Files.deleteIfExists(temp); } catch (IOException ignored) { }
    }

    private static List<String> canonicalizeNode(JsonNode node) {
        List<String> values = new ArrayList<String>();
        for (JsonNode value : node) {
            if (!value.isTextual()) throw new IllegalStateException("商品 ID 必须是字符串");
            values.add(value.asText());
        }
        return canonicalize(values);
    }

    private static List<String> canonicalize(Collection<?> requested) {
        if (requested == null) {
            throw new IllegalArgumentException("商品 ID 排除清单必须是字符串数组");
        }
        TreeSet<String> ids = new TreeSet<String>();
        for (Object value : requested) {
            if (!(value instanceof String)) throw new IllegalArgumentException("商品 ID 必须是字符串");
            String id = ((String) value).trim();
            if (!id.matches("[A-Za-z0-9_-]{1,128}")) {
                throw new IllegalArgumentException("商品 ID 必须是 1-128 位字母、数字、下划线或连字符");
            }
            ids.add(id);
        }
        return new ArrayList<String>(ids);
    }

    private static String revisionForCanonical(List<String> canonical) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < canonical.size(); i++) {
            if (i > 0) json.append(',');
            json.append('"').append(canonical.get(i)).append('"');
        }
        json.append(']');
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(json.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte value : digest) hex.append(String.format("%02x", value & 0xff));
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException("无法计算闲鱼商品排除版本", e);
        }
    }

    private static final class Snapshot {
        private final List<String> itemIds;
        private final Set<String> itemIdSet;
        private final String revision;

        private Snapshot(List<String> itemIds, String revision) {
            this.itemIds = Collections.unmodifiableList(new ArrayList<String>(itemIds));
            this.itemIdSet = Collections.unmodifiableSet(new TreeSet<String>(itemIds));
            this.revision = revision;
        }

        private static Snapshot empty() {
            List<String> empty = Collections.emptyList();
            return new Snapshot(empty, revisionForCanonical(empty));
        }
    }
}
