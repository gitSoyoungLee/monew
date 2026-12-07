package com.codeit.team2.monew.module.domain.notification.exception;

import com.codeit.team2.monew.module.common.exception.BaseException;
import java.util.Map;

public class SseConnectionLimitException extends BaseException {

    public SseConnectionLimitException(int maxTotal) {
        super(NotificationErrorCode.SSE_CONNECTION_LIMIT, Map.of("maxTotal", maxTotal));
    }
}
