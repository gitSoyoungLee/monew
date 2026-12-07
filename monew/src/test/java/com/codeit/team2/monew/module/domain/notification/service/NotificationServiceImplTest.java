package com.codeit.team2.monew.module.domain.notification.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.codeit.team2.monew.module.domain.notification.dto.CursorPageResponseNotificationDto;
import com.codeit.team2.monew.module.domain.notification.dto.NotificationDto;
import com.codeit.team2.monew.module.domain.notification.entity.Notification;
import com.codeit.team2.monew.module.domain.notification.entity.ResourceType;
import com.codeit.team2.monew.module.domain.notification.mapper.NotificationMapper;
import com.codeit.team2.monew.module.domain.notification.repository.NotificationRepository;
import com.codeit.team2.monew.module.domain.user.entity.User;
import com.codeit.team2.monew.module.domain.user.repository.UserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.SliceImpl;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class NotificationServiceImplTest {

    @Mock
    private NotificationRepository notificationRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private NotificationMapper notificationMapper;
    @InjectMocks
    private NotificationServiceImpl notificationService;

    @DisplayName("알림 확인 - 성공")
    @Test
    void confirmNotification() {
        // given
        UUID notificationId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        User user = mock(User.class);
        Notification notification = new Notification(user, "cotent", UUID.randomUUID(),
            ResourceType.COMMENT);
        ReflectionTestUtils.setField(notification, "id", notificationId);
        when(userRepository.existsById(userId)).thenReturn(true);
        when(notificationRepository.findById(notificationId)).thenReturn(Optional.of(notification));
        when(notification.getUser().getId()).thenReturn(userId);

        // when
        notificationService.confirmNotification(userId, notificationId);

        // then
        assertEquals(true, notification.isConfirmed());
    }

    @DisplayName("알림 확인 - 실패: 유저 검증 실패")
    @Test
    void confirmNotificationShouldFail1() {
        // given
        UUID notificationId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        when(userRepository.existsById(userId)).thenReturn(false);
        // when & then
        assertThrows(RuntimeException.class,
            () -> notificationService.confirmNotification(userId, notificationId));
    }

    @DisplayName("알림 확인 - 실패: 알림 검증 실패")
    @Test
    void confirmNotificationShouldFail2() {
        // given
        UUID notificationId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        when(userRepository.existsById(userId)).thenReturn(true);
        when(notificationRepository.findById(notificationId)).thenReturn(Optional.empty());
        // when & then
        assertThrows(RuntimeException.class,
            () -> notificationService.confirmNotification(userId, notificationId));
    }

    @DisplayName("알림 확인 - 실패: 알림의 소유자가 아님")
    @Test
    void confirmNotificationShouldFail3() {
        // given
        UUID notificationId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        User user = mock(User.class);
        Notification notification = new Notification(user, "cotent", UUID.randomUUID(),
            ResourceType.COMMENT);
        ReflectionTestUtils.setField(notification, "id", notificationId);
        when(userRepository.existsById(userId)).thenReturn(true);
        when(notificationRepository.findById(notificationId)).thenReturn(Optional.of(notification));
        when(notification.getUser().getId()).thenReturn(UUID.randomUUID());

        // when & then
        assertThrows(RuntimeException.class,
            () -> notificationService.confirmNotification(userId, notificationId));
    }

    @DisplayName("알림 전체 확인 - 성공")
    @Test
    void confirmAllNotifications() {
        // given
        UUID userId = UUID.randomUUID();
        User user = mock(User.class);
        when(userRepository.existsById(userId)).thenReturn(true);

        // when
        notificationService.confirmAllNotifications(userId);

        // then
        verify(notificationRepository).confirmAllByUserId(eq(userId), any(Instant.class));
    }

    @DisplayName("알림 전체 확인 - 실패")
    @Test
    void confirmAllNotificationsShouldFail() {
        // given
        UUID userId = UUID.randomUUID();
        when(userRepository.existsById(userId)).thenReturn(false);

        // when & then
        assertThrows(RuntimeException.class,
            () -> notificationService.confirmAllNotifications(userId));
    }

    @DisplayName("알림 목록 조회 - 성공")
    @Test
    void findAll() {
        // given
        User user = mock(User.class);
        UUID userId = UUID.randomUUID();

        Notification n1 = new Notification(user, "content", UUID.randomUUID(),
            ResourceType.COMMENT);
        Notification n2 = new Notification(user, "content", UUID.randomUUID(),
            ResourceType.COMMENT);
        Slice<Notification> slices = new SliceImpl<>(List.of(n1, n2), PageRequest.of(0, 5), false);
        when(userRepository.existsById(userId)).thenReturn(true);
        when(notificationRepository.findWithCursor(any(), any(), any(), anyInt())).thenReturn(
            slices);
        when(notificationRepository.countForPagination(userId)).thenReturn(2L);
        when(notificationMapper.toDto(any(Notification.class))).thenAnswer(invocation -> {
            Notification notification = invocation.getArgument(0);
            NotificationDto notificationDto = new NotificationDto(notification.getId(),
                notification.getCreatedAt(), notification.getUpdatedAt(),
                notification.isConfirmed(), userId, notification.getContent(),
                notification.getResourceType(), notification.getResourceId());
            return notificationDto;
        });
        // when
        CursorPageResponseNotificationDto result = notificationService.findAll(userId, null, null,
            5);

        // then
        assertNotNull(result);
        assertEquals(2L, result.totalElements());
        assertFalse(result.hasNext());
        assertNull(result.nextCursor());
        assertNull(result.nextCursor());
        verify(notificationRepository).findWithCursor(any(), any(), any(), anyInt());
        verify(notificationRepository).countForPagination(any());
    }

}
