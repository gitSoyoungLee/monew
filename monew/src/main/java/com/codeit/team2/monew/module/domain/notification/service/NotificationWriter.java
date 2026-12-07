package com.codeit.team2.monew.module.domain.notification.service;

import com.codeit.team2.monew.module.domain.notification.dto.NotificationDto;
import com.codeit.team2.monew.module.domain.notification.entity.Notification;
import com.codeit.team2.monew.module.domain.notification.entity.ResourceType;
import com.codeit.team2.monew.module.domain.notification.event.CommentLikedEvent;
import com.codeit.team2.monew.module.domain.notification.event.InterestArticlesRegisteredEvent;
import com.codeit.team2.monew.module.domain.notification.mapper.NotificationMapper;
import com.codeit.team2.monew.module.domain.notification.repository.NotificationRepository;
import com.codeit.team2.monew.module.domain.user.repository.UserRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 알림을 DB에 저장한다. (생성 전용)
 * 메서드가 끝나면 트랜잭션이 커밋되므로, 호출 측은 반환값을 받은 뒤 안전하게 실시간 전송을 할 수 있다.
 */
@Component
@RequiredArgsConstructor
public class NotificationWriter {

    private static final String INSERT_INTEREST_NOTIFICATIONS = """
        INSERT INTO notifications (id, user_id, content, resource_type, resource_id, confirmed, created_at)
        SELECT gen_random_uuid(), s.user_id, ?, 'INTEREST', ?, false, ?
        FROM subscriptions s
        WHERE s.interest_id = ?
        RETURNING id, user_id
        """;

    private final NotificationRepository notificationRepository;
    private final UserRepository userRepository;
    private final NotificationMapper notificationMapper;
    private final JdbcTemplate jdbcTemplate;

    @Transactional
    public NotificationDto createCommentLike(CommentLikedEvent event) {
        String content = event.likerNickname() + "님이 나의 댓글을 좋아합니다.";
        Notification notification = new Notification(
            userRepository.getReferenceById(event.authorId()), content, event.commentId(),
            ResourceType.COMMENT);
        return notificationMapper.toDto(notificationRepository.save(notification));
    }

    /**
     * 관심사 구독자 전원에게 알림을 SQL 한 번으로 만든다. (구독자를 애플리케이션 메모리로 가져오지 않음)
     *
     * @param reachable 실시간 전송이 가능한 사용자인지 판단 (SSE 연결 중인 사용자)
     * @return 실시간 전송할 알림만 (구독자 전체가 아니라 지금 연결된 사용자 몫)
     */
    @Transactional
    public InterestBulkResult createInterestBulk(InterestArticlesRegisteredEvent event,
        Predicate<UUID> reachable) {
        String content = event.interestName() + "와 관련된 기사가 " + event.articleCount()
            + "건 등록되었습니다.";
        Instant now = Instant.now();
        List<NotificationDto> toPush = new ArrayList<>();
        int[] created = {0};
        jdbcTemplate.query(INSERT_INTEREST_NOTIFICATIONS, rs -> {
            created[0]++;
            UUID userId = rs.getObject("user_id", UUID.class);
            if (reachable.test(userId)) {
                toPush.add(new NotificationDto(rs.getObject("id", UUID.class), now, null, false,
                    userId, content, ResourceType.INTEREST, event.interestId()));
            }
        }, content, event.interestId(), Timestamp.from(now), event.interestId());
        return new InterestBulkResult(created[0], toPush);
    }

    public record InterestBulkResult(int createdCount, List<NotificationDto> toPush) {

    }
}
