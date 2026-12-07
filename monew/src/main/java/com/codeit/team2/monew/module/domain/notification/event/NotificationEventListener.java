package com.codeit.team2.monew.module.domain.notification.event;

import com.codeit.team2.monew.module.domain.notification.dto.NotificationDto;
import com.codeit.team2.monew.module.domain.notification.push.NotificationPushPublisher;
import com.codeit.team2.monew.module.domain.notification.service.NotificationWriter;
import com.codeit.team2.monew.module.domain.notification.service.NotificationWriter.InterestBulkResult;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 원인 트랜잭션(좋아요, 기사 저장)이 커밋된 뒤에만 알림을 만들고, 알림이 커밋된 뒤에 실시간 전송한다.
 * <ul>
 *   <li>원인 트랜잭션이 롤백되면 이 리스너는 호출되지 않는다. (유령 알림 없음)</li>
 *   <li>@Async: 원인 요청/배치 스레드는 알림 생성을 기다리지 않는다.</li>
 *   <li>알림 생성이 실패해도 원인 작업에는 영향이 없다.</li>
 * </ul>
 */
@Slf4j
@Component
public class NotificationEventListener {

    private final NotificationWriter writer;
    private final NotificationPushPublisher pushPublisher;
    private final Timer commentLikeTimer;
    private final Timer interestTimer;

    public NotificationEventListener(NotificationWriter writer,
        NotificationPushPublisher pushPublisher, MeterRegistry meterRegistry) {
        this.writer = writer;
        this.pushPublisher = pushPublisher;
        this.commentLikeTimer = Timer.builder("notification.create")
            .tag("type", "comment").register(meterRegistry);
        this.interestTimer = Timer.builder("notification.create")
            .tag("type", "interest").register(meterRegistry);
    }

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(CommentLikedEvent event) {
        if (event.authorId().equals(event.likerId())) {
            return; // 자기 댓글에 누른 좋아요는 알리지 않는다
        }
        try {
            NotificationDto saved = commentLikeTimer.record(() -> writer.createCommentLike(event));
            pushPublisher.push(saved);
        } catch (RuntimeException e) {
            log.error("[Notification] comment like notification failed: commentId={}, likerId={}",
                event.commentId(), event.likerId(), e);
        }
    }

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(InterestArticlesRegisteredEvent event) {
        try {
            InterestBulkResult result = interestTimer.record(
                () -> writer.createInterestBulk(event, pushPublisher::isReachable));
            result.toPush().forEach(pushPublisher::push);
            log.info("[Notification] interest notifications created: interest={}, count={}, pushed={}",
                event.interestName(), result.createdCount(), result.toPush().size());
        } catch (RuntimeException e) {
            log.error("[Notification] interest notification failed: interestId={}",
                event.interestId(), e);
        }
    }
}
