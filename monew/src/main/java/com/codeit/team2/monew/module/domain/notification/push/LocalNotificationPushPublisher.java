package com.codeit.team2.monew.module.domain.notification.push;

import com.codeit.team2.monew.module.domain.notification.dto.NotificationDto;
import com.codeit.team2.monew.module.domain.notification.sse.SseConnectionManager;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 서버 1대 기준: 이 서버에 SSE로 연결된 사용자에게 바로 보낸다.
 */
@Component
@RequiredArgsConstructor
public class LocalNotificationPushPublisher implements NotificationPushPublisher {

    private final SseConnectionManager sseConnectionManager;

    @Override
    public boolean isReachable(UUID userId) {
        return sseConnectionManager.isConnected(userId);
    }

    @Override
    public void push(NotificationDto notification) {
        sseConnectionManager.send(notification.userId(), SseConnectionManager.NOTIFICATION_EVENT,
            notification.id().toString(), notification);
    }
}
