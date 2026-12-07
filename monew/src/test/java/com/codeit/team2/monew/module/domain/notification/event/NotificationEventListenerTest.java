package com.codeit.team2.monew.module.domain.notification.event;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.codeit.team2.monew.module.domain.notification.dto.NotificationDto;
import com.codeit.team2.monew.module.domain.notification.entity.ResourceType;
import com.codeit.team2.monew.module.domain.notification.push.NotificationPushPublisher;
import com.codeit.team2.monew.module.domain.notification.service.NotificationWriter;
import com.codeit.team2.monew.module.domain.notification.service.NotificationWriter.InterestBulkResult;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class NotificationEventListenerTest {

    @Mock
    private NotificationWriter writer;
    @Mock
    private NotificationPushPublisher pushPublisher;

    private NotificationEventListener listener;

    @BeforeEach
    void setUp() {
        listener = new NotificationEventListener(writer, pushPublisher, new SimpleMeterRegistry());
    }

    private NotificationDto dto(UUID userId, ResourceType type) {
        return new NotificationDto(UUID.randomUUID(), Instant.now(), null, false, userId,
            "content", type, UUID.randomUUID());
    }

    @DisplayName("댓글 좋아요: 알림을 저장한 뒤에 실시간 전송한다")
    @Test
    void commentLikeSavesThenPushes() {
        UUID authorId = UUID.randomUUID();
        CommentLikedEvent event = new CommentLikedEvent(UUID.randomUUID(), authorId,
            UUID.randomUUID(), "영희");
        NotificationDto saved = dto(authorId, ResourceType.COMMENT);
        when(writer.createCommentLike(event)).thenReturn(saved);

        listener.on(event);

        InOrder order = inOrder(writer, pushPublisher);
        order.verify(writer).createCommentLike(event);
        order.verify(pushPublisher).push(saved);
    }

    @DisplayName("댓글 좋아요: 자기 댓글에 누른 좋아요는 알리지 않는다")
    @Test
    void selfLikeIsIgnored() {
        UUID userId = UUID.randomUUID();

        listener.on(new CommentLikedEvent(UUID.randomUUID(), userId, userId, "철수"));

        verifyNoInteractions(writer, pushPublisher);
    }

    @DisplayName("댓글 좋아요: 알림 저장이 실패하면 전송하지 않고 예외를 밖으로 던지지 않는다")
    @Test
    void commentLikeFailureIsContained() {
        CommentLikedEvent event = new CommentLikedEvent(UUID.randomUUID(), UUID.randomUUID(),
            UUID.randomUUID(), "영희");
        when(writer.createCommentLike(event)).thenThrow(new IllegalStateException("db down"));

        listener.on(event);

        verify(pushPublisher, never()).push(any());
    }

    @DisplayName("관심사 기사: 연결된 사용자 몫의 알림만 전송한다")
    @Test
    void interestPushesOnlyReachable() {
        InterestArticlesRegisteredEvent event = new InterestArticlesRegisteredEvent(
            UUID.randomUUID(), "AI", 3);
        NotificationDto reachable = dto(UUID.randomUUID(), ResourceType.INTEREST);
        when(writer.createInterestBulk(eq(event), any()))
            .thenReturn(new InterestBulkResult(12_500, List.of(reachable)));

        listener.on(event);

        verify(pushPublisher).push(reachable);
    }
}
