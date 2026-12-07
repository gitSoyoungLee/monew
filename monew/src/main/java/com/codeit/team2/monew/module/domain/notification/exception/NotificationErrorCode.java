package com.codeit.team2.monew.module.domain.notification.exception;

import com.codeit.team2.monew.module.common.exception.ErrorCode;
import org.springframework.http.HttpStatus;

public enum NotificationErrorCode implements ErrorCode {

    NOTIFICATION_NOT_FOUND(HttpStatus.NOT_FOUND, "알림 정보를 찾을 수 없습니다."),
    NOTIFICATION_ACCESS_DENIED(HttpStatus.BAD_REQUEST, "접근 불가능한 알림입니다."),
    SSE_CONNECTION_LIMIT(HttpStatus.SERVICE_UNAVAILABLE, "실시간 알림 연결 수가 가득 찼습니다.");
    private final HttpStatus status;
    private final String message;

    NotificationErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    @Override
    public HttpStatus getHttpStatus() {
        return this.status;
    }

    @Override
    public String getMessage() {
        return this.message;
    }
}
