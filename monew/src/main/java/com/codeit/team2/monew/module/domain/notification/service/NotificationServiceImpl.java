package com.codeit.team2.monew.module.domain.notification.service;

import com.codeit.team2.monew.module.domain.notification.dto.CursorPageResponseNotificationDto;
import com.codeit.team2.monew.module.domain.notification.dto.NotificationDto;
import com.codeit.team2.monew.module.domain.notification.entity.Notification;
import com.codeit.team2.monew.module.domain.notification.exception.NotificationAccessDeniedException;
import com.codeit.team2.monew.module.domain.notification.exception.NotificationNotFoundException;
import com.codeit.team2.monew.module.domain.notification.mapper.NotificationMapper;
import com.codeit.team2.monew.module.domain.notification.repository.NotificationRepository;
import com.codeit.team2.monew.module.domain.user.exception.UserNotFoundException;
import com.codeit.team2.monew.module.domain.user.repository.UserRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Slf4j
@RequiredArgsConstructor
public class NotificationServiceImpl implements NotificationService {

    private final NotificationRepository notificationRepository;
    private final UserRepository userRepository;
    private final NotificationMapper notificationMapper;

    @Transactional
    @Override
    public void confirmNotification(UUID userId, UUID notificationId) {
        // 사용자 정보 확인
        if (!userRepository.existsById(userId)) {
            log.debug("[Notification Confirm] Failed: User not found - userId: {}", userId);
            throw new UserNotFoundException(userId);
        }
        Notification notification = notificationRepository.findById(notificationId)
            .orElseThrow(() -> {
                log.debug(
                    "[Notification Confirm] Failed: Notification not found - notificationId: {}",
                    notificationId);
                return new NotificationNotFoundException(notificationId);
            });

        if (!notification.getUser().getId().equals(userId)) {
            log.debug(
                "[Notification Confirm] Failed: User Access Denied - userId: {}, notificationId = {}",
                userId, notificationId);
            throw new NotificationAccessDeniedException(userId, notificationId);
        }

        notification.confirm();
    }

    @Transactional
    @Override
    public void confirmAllNotifications(UUID userId) {
        // 사용자 정보 확인
        if (!userRepository.existsById(userId)) {
            log.debug("[Notification Confirm] Failed: User not found - userId: {}", userId);
            throw new UserNotFoundException(userId);
        }
        notificationRepository.confirmAllByUserId(userId, Instant.now());
    }

    @Transactional(readOnly = true)
    @Override
    public CursorPageResponseNotificationDto findAll(UUID userId, Instant cursor, Instant after,
        int limit) {
        // 사용자 정보 확인
        if (!userRepository.existsById(userId)) {
            log.debug("[Notification Find] Failed: User not found - userId: {}", userId);
            throw new UserNotFoundException(userId);
        }
        // 정렬 조건은 시간 순으로 고정
        Slice<Notification> slices = notificationRepository.findWithCursor(userId, cursor,
            after, limit);
        // dto로 변환
        List<Notification> notifications = slices.getContent();
        List<NotificationDto> notificationDtos = notifications.stream()
            .map(notification -> notificationMapper.toDto(notification))
            .collect(Collectors.toList());

        int size = slices.getSize();
        boolean hasNext = slices.hasNext();
        Instant nextCursor = null;
        Instant nextAfter = null;
        if (hasNext) {
            nextCursor = notificationDtos.get(notificationDtos.size() - 1).createdAt();
            nextAfter = nextCursor;
        }
        long totalElements = notificationRepository.countForPagination(userId);

        return new CursorPageResponseNotificationDto(notificationDtos, nextCursor, nextAfter, size,
            totalElements, hasNext);
    }
}
