package com.codeit.team2.monew.module.domain.notification.service;

import com.codeit.team2.monew.module.domain.notification.dto.CursorPageResponseNotificationDto;
import java.time.Instant;
import java.util.UUID;

public interface NotificationService {

    // 알림 생성은 이벤트 기반으로 처리된다: event.NotificationEventListener → NotificationWriter

    // 개별 알림 확인
    void confirmNotification(UUID userID, UUID notificationId);

    // 전체 알림 확인
    void confirmAllNotifications(UUID userId);

    // 알림 목록 조회 - 커서페이지네이션
    CursorPageResponseNotificationDto findAll(UUID userId, Instant cursor, Instant after,
        int limit);
}
