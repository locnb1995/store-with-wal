package com.locnb2.store_with_wal.domain.service;

import com.locnb2.store_with_wal.domain.exception.BusinessException;
import com.locnb2.store_with_wal.infras.config.SnapshotService;
import com.locnb2.store_with_wal.infras.config.WalCrc32;
import com.locnb2.store_with_wal.infras.config.WalLogService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeyValueStoreServiceWalTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldAppendWalWithCrcAndRecoverStateInOrder() {
        WalLogService walLogService = createWalLogService();
        SnapshotService snapshotService = createSnapshotService();
        walLogService.initialize();

        KeyValueStoreService writeService = new KeyValueStoreService(walLogService, snapshotService, 500);
        writeService.create("k1", "v1");
        writeService.update("k1", "v2");
        writeService.create("k2", "v3");
        writeService.deleteByKey("k2");

        List<String> lines = walLogService.readAllLines();
        assertEquals(4, lines.size());
        assertEquals("INSERT|k1|v1|" + WalCrc32.forInsertOrPut("INSERT", "k1", "v1"), lines.get(0));
        assertEquals("PUT|k1|v2|" + WalCrc32.forInsertOrPut("PUT", "k1", "v2"), lines.get(1));
        assertEquals("INSERT|k2|v3|" + WalCrc32.forInsertOrPut("INSERT", "k2", "v3"), lines.get(2));
        assertEquals("DELETE|k2||" + WalCrc32.forDelete("k2"), lines.get(3));

        KeyValueStoreService recoveredService = new KeyValueStoreService(walLogService, snapshotService, 500);
        recoveredService.recoverOnStartup();

        assertEquals("v2", recoveredService.getByKey("k1").value());
        assertThrows(BusinessException.class, () -> recoveredService.getByKey("k2"));
        assertTrue(walLogService.readAllLines().isEmpty());
        assertTrue(snapshotService.load().map(m -> m.get("k1")).orElse("").equals("v2"));
    }

    @Test
    void shouldStopAtCorruptedCrcAndTruncateTail() throws Exception {
        WalLogService walLogService = createWalLogService();
        SnapshotService snapshotService = createSnapshotService();
        walLogService.initialize();

        KeyValueStoreService writeService = new KeyValueStoreService(walLogService, snapshotService, 500);
        writeService.create("k1", "v1");
        writeService.create("k2", "v2");
        writeService.create("k3", "v3");

        Path walPath = tempDir.resolve("storage").resolve("wal.log");
        List<String> lines = Files.readAllLines(walPath, StandardCharsets.UTF_8);
        String corruptedLine = lines.get(1).replaceAll("\\|\\d+$", "|0");
        lines.set(1, corruptedLine);
        Files.write(walPath, lines, StandardCharsets.UTF_8);

        KeyValueStoreService recoveredService = new KeyValueStoreService(walLogService, snapshotService, 500);
        recoveredService.recoverOnStartup();

        assertEquals("v1", recoveredService.getByKey("k1").value());
        assertThrows(BusinessException.class, () -> recoveredService.getByKey("k2"));
        assertThrows(BusinessException.class, () -> recoveredService.getByKey("k3"));
        assertTrue(walLogService.readAllLines().isEmpty());
    }

    @Test
    void shouldCompactWhenWalReachesThreshold() {
        WalLogService walLogService = createWalLogService();
        SnapshotService snapshotService = createSnapshotService();
        walLogService.initialize();

        KeyValueStoreService service = new KeyValueStoreService(walLogService, snapshotService, 3);
        service.recoverOnStartup();

        service.create("k1", "v1");
        service.create("k2", "v2");
        service.create("k3", "v3");

        assertEquals(3, walLogService.lineCount());

        service.compactIfNeeded();

        assertEquals(0, walLogService.lineCount());
        Map<String, String> snapshot = snapshotService.load().orElseThrow();
        assertEquals("v1", snapshot.get("k1"));
        assertEquals("v2", snapshot.get("k2"));
        assertEquals("v3", snapshot.get("k3"));
        assertEquals("v3", service.getByKey("k3").value());
    }

    @Test
    void shouldRecoverFromSnapshotAndWalDelta() {
        WalLogService walLogService = createWalLogService();
        SnapshotService snapshotService = createSnapshotService();
        walLogService.initialize();

        KeyValueStoreService service = new KeyValueStoreService(walLogService, snapshotService, 500);
        service.create("k1", "v1");
        snapshotService.save(Map.of("k1", "v1"));
        walLogService.truncateAll();

        service.update("k1", "v2");
        service.create("k2", "v3");

        KeyValueStoreService recovered = new KeyValueStoreService(walLogService, snapshotService, 500);
        recovered.recoverOnStartup();

        assertEquals("v2", recovered.getByKey("k1").value());
        assertEquals("v3", recovered.getByKey("k2").value());
        assertTrue(walLogService.readAllLines().isEmpty());
    }

    private WalLogService createWalLogService() {
        Path walPath = tempDir.resolve("storage").resolve("wal.log");
        return new WalLogService(walPath.toString());
    }

    private SnapshotService createSnapshotService() {
        Path snapshotPath = tempDir.resolve("storage").resolve("snapshot.dat");
        return new SnapshotService(snapshotPath.toString());
    }
}
