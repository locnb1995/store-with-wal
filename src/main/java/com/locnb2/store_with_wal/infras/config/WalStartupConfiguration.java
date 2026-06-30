package com.locnb2.store_with_wal.infras.config;

import com.locnb2.store_with_wal.domain.service.KeyValueStoreService;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Khởi tạo WAL và chạy recovery trước khi app nhận HTTP request.
 */
@Configuration
public class WalStartupConfiguration {

    @Bean
    public ApplicationRunner walRecoveryRunner(
            WalLogService walLogService,
            KeyValueStoreService keyValueStoreService
    ) {
        return args -> {
            walLogService.initialize();
            keyValueStoreService.recoverOnStartup();
        };
    }
}
