package com.locnb2.store_with_wal.infras.config;

import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

/**
 * Tính CRC32 cho record WAL — phát hiện dòng bị ghi dở hoặc corrupt khi crash.
 * <p>
 * Công thức:
 * <ul>
 *   <li>INSERT/PUT: {@code crc32(operation + key + value)}</li>
 *   <li>DELETE: {@code crc32("DELETE" + key)}</li>
 * </ul>
 */
public final class WalCrc32 {

    private WalCrc32() {
    }

    public static String compute(String payload) {
        CRC32 crc32 = new CRC32();
        crc32.update(payload.getBytes(StandardCharsets.UTF_8));
        return Long.toUnsignedString(crc32.getValue());
    }

    public static String forInsertOrPut(String operation, String key, String value) {
        return compute(operation + key + value);
    }

    public static String forDelete(String key) {
        return compute("DELETE" + key);
    }
}
