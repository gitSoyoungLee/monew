package com.codeit.team2.monew.module.domain.notification.event;

import java.util.UUID;

/**
 * 댓글에 좋아요가 눌렸다는 사건. 좋아요 트랜잭션이 커밋된 뒤 알림 생성에 쓰인다.
 * 다른 스레드에서 처리되므로 엔티티 대신 ID와 값만 담는다. (LAZY 로딩 예외 방지)
 */
public record CommentLikedEvent(
    UUID commentId,
    UUID authorId,
    UUID likerId,
    String likerNickname
) {

}
