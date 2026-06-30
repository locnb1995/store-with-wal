package com.locnb2.store_with_wal.infras.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Quản lý file WAL append-only ({@code storage/wal.log}).
 * <p>
 * Format mỗi dòng: {@code OP|key|value|crc32} (DELETE: {@code DELETE|key||crc32}).
 * Thread-safety do {@code writeLock} ở {@link com.locnb2.store_with_wal.domain.service.KeyValueStoreService}.
 */
@Component
public class WalLogService {

    private final Path walPath;

    public WalLogService(@Value("${app.wal.file-path:storage/wal.log}") String walFilePath) {
        this.walPath = Paths.get(walFilePath);
    }

    /** Tạo thư mục và file WAL nếu chưa có (gọi 1 lần lúc startup). */
    public void initialize() {
        try {
            Path parent = walPath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            if (Files.notExists(walPath)) {
                Files.createFile(walPath);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Cannot initialize WAL file: " + walPath, e);
        }
    }

    public void appendInsert(String key, String value) {
        String crc = WalCrc32.forInsertOrPut("INSERT", key, value);
        append("INSERT|" + key + "|" + value + "|" + crc + System.lineSeparator());
    }

    public void appendPut(String key, String value) {
        String crc = WalCrc32.forInsertOrPut("PUT", key, value);
        append("PUT|" + key + "|" + value + "|" + crc + System.lineSeparator());
    }

    public void appendDelete(String key) {
        String crc = WalCrc32.forDelete(key);
        append("DELETE|" + key + "||" + crc + System.lineSeparator());
    }

    /** Ghi nối cuối file — không sửa dòng cũ (append-only). */
    private void append(String line) {
        try {
            Files.writeString(
                    walPath,
                    line,
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND
            );
        } catch (IOException e) {
            throw new IllegalStateException("Cannot append WAL record", e);
        }
    }

    public List<String> readAllLines() {
        try {
            return Files.readAllLines(walPath, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read WAL file", e);
        }
    }

    /** Giữ lại {@code validLineCount} dòng đầu, bỏ tail (dùng khi gặp CRC lỗi). */
    public void truncateToValidLines(int validLineCount) {
        List<String> lines = readAllLines();
        if (validLineCount >= lines.size()) {
            return;
        }
        List<String> validLines = new ArrayList<>(lines.subList(0, validLineCount));
        try {
            Files.write(walPath, validLines, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot truncate WAL file", e);
        }
    }

    public int lineCount() {
        int count = 0;
        for (String line : readAllLines()) {
            if (line != null && !line.isBlank()) {
                count++;
            }
        }
        return count;
    }

    /** Xóa toàn bộ nội dung WAL (sau khi state đã được snapshot). */
    public void truncateAll() {
        try {
            Files.write(walPath, List.of(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot truncate WAL file", e);
        }
    }
}
