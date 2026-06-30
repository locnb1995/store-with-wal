package com.locnb2.store_with_wal.infras.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lưu/đọc snapshot — ảnh chụp toàn bộ map tại một thời điểm.
 * <p>
 * Ghi atomic: {@code snapshot.dat.tmp} -> rename {@code snapshot.dat}.
 * Thread-safety do {@code writeLock} ở {@link com.locnb2.store_with_wal.domain.service.KeyValueStoreService}.
 */
@Component
public class SnapshotService {

    private static final int SNAPSHOT_VERSION = 1;
    private static final Pattern ENTRY_PATTERN = Pattern.compile("\"((?:\\\\.|[^\"\\\\])*)\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"");

    private final Path snapshotPath;

    public SnapshotService(@Value("${app.snapshot.file-path:storage/snapshot.dat}") String snapshotFilePath) {
        this.snapshotPath = Paths.get(snapshotFilePath);
    }

    /**
     * Ghi snapshot từ map. Dùng file tạm + rename để crash giữa chừng
     * không làm hỏng snapshot cũ.
     */
    public void save(Map<String, String> entries) {
        try {
            Path parent = snapshotPath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }

            String content = toJson(new TreeMap<>(entries));
            Path tmpPath = snapshotPath.resolveSibling(snapshotPath.getFileName() + ".tmp");
            Files.writeString(tmpPath, content, StandardCharsets.UTF_8);
            Files.move(tmpPath, snapshotPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot save snapshot: " + snapshotPath, e);
        }
    }

    /**
     * Đọc snapshot. Trả empty nếu file không tồn tại hoặc bị corrupt
     * (fallback replay WAL thuần).
     */
    public Optional<Map<String, String>> load() {
        if (Files.notExists(snapshotPath)) {
            return Optional.empty();
        }
        try {
            String content = Files.readString(snapshotPath, StandardCharsets.UTF_8);
            return Optional.of(fromJson(content));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    static String toJson(Map<String, String> entries) {
        StringBuilder builder = new StringBuilder();
        builder.append("{\"version\":").append(SNAPSHOT_VERSION).append(",\"entries\":{");
        boolean first = true;
        for (Map.Entry<String, String> entry : entries.entrySet()) {
            if (!first) {
                builder.append(',');
            }
            builder.append('"').append(escape(entry.getKey())).append("\":\"")
                    .append(escape(entry.getValue())).append('"');
            first = false;
        }
        builder.append("}}");
        return builder.toString();
    }

    static Map<String, String> fromJson(String content) {
        int entriesStart = content.indexOf("\"entries\"");
        if (entriesStart < 0) {
            throw new IllegalArgumentException("Invalid snapshot format");
        }
        int objectStart = content.indexOf('{', entriesStart);
        int objectEnd = content.lastIndexOf('}');
        if (objectStart < 0 || objectEnd <= objectStart) {
            throw new IllegalArgumentException("Invalid snapshot format");
        }

        String entriesJson = content.substring(objectStart + 1, objectEnd);
        Map<String, String> result = new HashMap<>();
        Matcher matcher = ENTRY_PATTERN.matcher(entriesJson);
        while (matcher.find()) {
            result.put(unescape(matcher.group(1)), unescape(matcher.group(2)));
        }
        return result;
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
    }

    private static String unescape(String value) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char current = value.charAt(i);
            if (current == '\\' && i + 1 < value.length()) {
                char next = value.charAt(i + 1);
                switch (next) {
                    case '\\', '"', 'n', 'r' -> {
                        builder.append(switch (next) {
                            case '\\' -> '\\';
                            case '"' -> '"';
                            case 'n' -> '\n';
                            case 'r' -> '\r';
                            default -> next;
                        });
                        i++;
                        continue;
                    }
                    default -> {
                    }
                }
            }
            builder.append(current);
        }
        return builder.toString();
    }
}
