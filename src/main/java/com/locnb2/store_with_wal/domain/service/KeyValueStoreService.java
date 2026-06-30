package com.locnb2.store_with_wal.domain.service;

import com.locnb2.store_with_wal.application.dto.KeyValueResponse;
import com.locnb2.store_with_wal.domain.exception.BusinessException;
import com.locnb2.store_with_wal.infras.constant.ErrorCode;
import com.locnb2.store_with_wal.infras.config.SnapshotService;
import com.locnb2.store_with_wal.infras.config.WalCrc32;
import com.locnb2.store_with_wal.infras.config.WalLogService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Lõi key-value store in-memory.
 * <p>
 * Nguyên tắc ghi: append WAL trước, cập nhật map sau.
 * Đồng bộ ghi/compact/recovery bằng {@link #writeLock}; GET không cần lock.
 * <p>
 * Recovery: snapshot (nếu có) -> replay WAL -> snapshot lại -> truncate WAL.
 */
@Service
public class KeyValueStoreService {

    private final ConcurrentMap<String, String> data = new ConcurrentHashMap<>();
    private final WalLogService walLogService;
    private final SnapshotService snapshotService;
    private final ReentrantLock writeLock = new ReentrantLock();
    private final int compactLineThreshold;

    /** Chặn compact cho đến khi recovery startup xong. */
    private volatile boolean recovered;

    public KeyValueStoreService(
            WalLogService walLogService,
            SnapshotService snapshotService,
            @Value("${app.wal.compact.line-threshold:500}") int compactLineThreshold
    ) {
        this.walLogService = walLogService;
        this.snapshotService = snapshotService;
        this.compactLineThreshold = compactLineThreshold;
    }

    public boolean isRecovered() {
        return recovered;
    }

    /** INSERT: key chưa tồn tại. Ghi WAL rồi put vào map. */
    public KeyValueResponse create(String key, String value) {
        writeLock.lock();
        try {
            validateInput(key, value);
            if (data.containsKey(key)) {
                throw new BusinessException(ErrorCode.KEY_ALREADY_EXISTS);
            }
            walLogService.appendInsert(key, value);
            data.put(key, value);
            return KeyValueResponse.of(key, value);
        } finally {
            writeLock.unlock();
        }
    }

    /** PUT: key phải tồn tại. Ghi WAL rồi cập nhật map. */
    public KeyValueResponse update(String key, String value) {
        writeLock.lock();
        try {
            validateInput(key, value);
            if (!data.containsKey(key)) {
                throw new BusinessException(ErrorCode.KEY_NOT_FOUND);
            }
            walLogService.appendPut(key, value);
            data.put(key, value);
            return KeyValueResponse.of(key, value);
        } finally {
            writeLock.unlock();
        }
    }

    /** GET: chỉ đọc map, không đụng WAL. */
    public KeyValueResponse getByKey(String key) {
        validateKey(key);
        String value = data.get(key);
        if (value == null) {
            throw new BusinessException(ErrorCode.KEY_NOT_FOUND);
        }
        return KeyValueResponse.of(key, value);
    }

    /** DELETE: ghi tombstone vào WAL rồi remove khỏi map. */
    public void deleteByKey(String key) {
        writeLock.lock();
        try {
            validateKey(key);
            if (!data.containsKey(key)) {
                throw new BusinessException(ErrorCode.KEY_NOT_FOUND);
            }
            walLogService.appendDelete(key);
            data.remove(key);
        } finally {
            writeLock.unlock();
        }
    }

    /**
     * Recovery khi app khởi động (gọi từ {@link com.locnb2.store_with_wal.infras.config.WalStartupConfiguration}).
     * <ol>
     *   <li>Load snapshot vào map</li>
     *   <li>Replay WAL delta, verify CRC</li>
     *   <li>Snapshot lại toàn bộ state</li>
     *   <li>Truncate WAL về rỗng</li>
     * </ol>
     */
    public void recoverOnStartup() {
        writeLock.lock();
        try {
            data.clear();
            snapshotService.load().ifPresent(data::putAll);
            replayWalWithCrcTruncate();
            snapshotService.save(snapshotCopy());
            walLogService.truncateAll();
            recovered = true;
        } finally {
            writeLock.unlock();
        }
    }

    /**
     * Compact định kỳ: khi WAL đủ dài thì snapshot map và reset WAL.
     * Được gọi bởi {@link com.locnb2.store_with_wal.infras.config.WalCompactionScheduler}.
     */
    public void compactIfNeeded() {
        if (!recovered || walLogService.lineCount() < compactLineThreshold) {
            return;
        }

        writeLock.lock();
        try {
            // Double-check sau khi acquire lock (tránh compact không cần thiết).
            if (walLogService.lineCount() < compactLineThreshold) {
                return;
            }
            snapshotService.save(snapshotCopy());
            walLogService.truncateAll();
        } finally {
            writeLock.unlock();
        }
    }

    /**
     * Replay WAL tuần tự; gặp CRC lỗi thì dừng và truncate tail hỏng.
     */
    void replayWalWithCrcTruncate() {
        List<String> lines = walLogService.readAllLines();
        int validLineCount = 0;
        for (String line : lines) {
            if (line == null || line.isBlank()) {
                continue;
            }
            if (!applyWalLine(line)) {
                break;
            }
            validLineCount++;
        }
        walLogService.truncateToValidLines(validLineCount);
    }

    /** Copy map để snapshot — tránh iterate trực tiếp khi có thể có thay đổi. */
    private Map<String, String> snapshotCopy() {
        return new HashMap<>(data);
    }

    /**
     * Parse và apply 1 dòng WAL. Trả false nếu format sai hoặc CRC không khớp.
     */
    private boolean applyWalLine(String line) {
        String[] parts = line.split("\\|", 4);
        if (parts.length < 3) {
            return false;
        }

        String operation = parts[0];
        String key = parts[1];

        if ("DELETE".equals(operation)) {
            if (parts.length != 4) {
                return false;
            }
            String crc = parts[3];
            if (!WalCrc32.forDelete(key).equals(crc)) {
                return false;
            }
            data.remove(key);
            return true;
        }

        if ("INSERT".equals(operation) || "PUT".equals(operation)) {
            if (parts.length != 4) {
                return false;
            }
            String value = parts[2];
            String crc = parts[3];
            if (!WalCrc32.forInsertOrPut(operation, key, value).equals(crc)) {
                return false;
            }
            data.put(key, value);
            return true;
        }

        return false;
    }

    private void validateInput(String key, String value) {
        validateKey(key);
        if (value == null || value.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        // Ký tự đặc biệt phá format pipe-delimited của WAL.
        if (value.contains("|") || value.contains("\n") || value.contains("\r")) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
    }

    private void validateKey(String key) {
        if (key == null || key.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        if (key.contains("|") || key.contains("\n") || key.contains("\r")) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
    }
}
