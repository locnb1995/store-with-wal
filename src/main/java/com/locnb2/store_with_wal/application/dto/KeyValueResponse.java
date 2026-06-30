package com.locnb2.store_with_wal.application.dto;

public record KeyValueResponse(String key, String value) {
    public static KeyValueResponse of(String key, String value) {
        return new KeyValueResponse(key, value);
    }
}
