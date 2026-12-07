package com.codeit.team2.monew.module.domain.notification.push;

import com.codeit.team2.monew.module.domain.notification.dto.NotificationDto;
import java.util.UUID;

/**
 * DB에 커밋된 알림을 사용자에게 실시간으로 전달한다.
 * 지금은 서버 1대 기준 구현(LocalNotificationPushPublisher)만 있고,
 * 서버가 여러 대가 되면 Redis Pub/Sub 구현으로 교체한다. (호출하는 쪽은 바뀌지 않음)
 */
public interface NotificationPushPublisher {

    /**
     * 이 사용자에게 실시간으로 보낼 수 있는지. (대량 알림에서 전송 대상만 골라내는 데 쓴다)
     */
    boolean isReachable(UUID userId);

    void push(NotificationDto notification);
}
