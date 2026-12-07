package com.codeit.team2.monew.module.domain.notification.event;

import java.util.UUID;

/**
 * 관심사와 관련된 새 기사가 저장되었다는 사건. 기사 배치 청크가 커밋된 뒤 구독자 알림 생성에 쓰인다.
 */
public record InterestArticlesRegisteredEvent(
    UUID interestId,
    String interestName,
    int articleCount
) {

}
