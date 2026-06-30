package com.locnb2.store_with_wal.application.dto;

import com.locnb2.store_with_wal.infras.constant.ErrorCode;

public record ApiResponse<T>(String code, String desc, T data) {
    public static <T> ApiResponse<T> success(T data) {
        return new ApiResponse<>(ErrorCode.SUCCESS.getCode(), ErrorCode.SUCCESS.getDesc(), data);
    }

    public static <T> ApiResponse<T> error(ErrorCode errorCode, T data) {
        return new ApiResponse<>(errorCode.getCode(), errorCode.getDesc(), data);
    }
}
