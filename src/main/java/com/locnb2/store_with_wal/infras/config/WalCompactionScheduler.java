package com.locnb2.store_with_wal.infras.config;

import com.locnb2.store_with_wal.domain.service.KeyValueStoreService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Thread nền compact WAL định kỳ.
 * <p>
 * Mỗi {@code check-interval-ms}: nếu WAL >= {@code line-threshold} dòng
 * thì gọi {@link KeyValueStoreService#compactIfNeeded()}.
 */
@Component
public class WalCompactionScheduler {

    private final KeyValueStoreService keyValueStoreService;
    private final long checkIntervalMs;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "wal-compaction");
        thread.setDaemon(true);
        return thread;
    });

    public WalCompactionScheduler(
            KeyValueStoreService keyValueStoreService,
            @Value("${app.wal.compact.check-interval-ms:5000}") long checkIntervalMs
    ) {
        this.keyValueStoreService = keyValueStoreService;
        this.checkIntervalMs = checkIntervalMs;
    }

    @PostConstruct
    public void start() {
        scheduler.scheduleAtFixedRate(
                keyValueStoreService::compactIfNeeded,
                checkIntervalMs,
                checkIntervalMs,
                TimeUnit.MILLISECONDS
        );
    }

    @PreDestroy
    public void shutdown() {
        scheduler.shutdown();
    }
}
