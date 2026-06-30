package com.locnb2.store_with_wal.domain.exception;

import com.locnb2.store_with_wal.infras.constant.ErrorCode;

/** Lỗi nghiệp vụ có kiểm soát — được {@code GlobalExceptionHandler} bọc thành ApiResponse. */
public class BusinessException extends RuntimeException {
    private final ErrorCode errorCode;

    public BusinessException(ErrorCode errorCode) {
        super(errorCode.getDesc());
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
