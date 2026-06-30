package com.locnb2.store_with_wal.application.controller;

import com.locnb2.store_with_wal.application.dto.ApiResponse;
import com.locnb2.store_with_wal.application.dto.KeyValueResponse;
import com.locnb2.store_with_wal.application.dto.KeyValueUpsertRequest;
import com.locnb2.store_with_wal.domain.service.KeyValueStoreService;
import org.springframework.web.bind.annotation.*;

/**
 * REST API key-value. Controller mỏng — toàn bộ logic nằm ở {@link KeyValueStoreService}.
 */
@RestController
@RequestMapping("/api/kv")
public class KeyValueStoreController {

    private final KeyValueStoreService keyValueStoreService;

    public KeyValueStoreController(KeyValueStoreService keyValueStoreService) {
        this.keyValueStoreService = keyValueStoreService;
    }

    @PostMapping("/{key}")
    public ApiResponse<KeyValueResponse> create(
            @PathVariable String key,
            @RequestBody KeyValueUpsertRequest request
    ) {
        return ApiResponse.success(keyValueStoreService.create(key, request.value()));
    }

    @PutMapping("/{key}")
    public ApiResponse<KeyValueResponse> update(
            @PathVariable String key,
            @RequestBody KeyValueUpsertRequest request
    ) {
        return ApiResponse.success(keyValueStoreService.update(key, request.value()));
    }

    @GetMapping("/{key}")
    public ApiResponse<KeyValueResponse> getByKey(@PathVariable String key) {
        return ApiResponse.success(keyValueStoreService.getByKey(key));
    }

    @DeleteMapping("/{key}")
    public ApiResponse<Void> deleteByKey(@PathVariable String key) {
        keyValueStoreService.deleteByKey(key);
        return ApiResponse.success(null);
    }
}
