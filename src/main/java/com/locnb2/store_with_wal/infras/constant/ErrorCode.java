package com.locnb2.store_with_wal.infras.constant;

/** Mã lỗi nghiệp vụ — map sang {@code ApiResponse.code}. */
public enum ErrorCode {
    SUCCESS("S200", "Success"),
    KEY_NOT_FOUND("KV404", "Key not found"),
    KEY_ALREADY_EXISTS("KV409", "Key already exists"),
    BAD_REQUEST("KV400", "Bad request"),
    INTERNAL_ERROR("KV500", "Internal server error");

    private final String code;
    private final String desc;

    ErrorCode(String code, String desc) {
        this.code = code;
        this.desc = desc;
    }

    public String getCode() {
        return code;
    }

    public String getDesc() {
        return desc;
    }
}
