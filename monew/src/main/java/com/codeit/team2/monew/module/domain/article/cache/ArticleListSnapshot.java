package com.codeit.team2.monew.module.domain.article.cache;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 기사 목록 첫 페이지의 "공용" 스냅샷. 캐시에 저장되는 유일한 객체다.
 * <p>
 * 담는 것: 배치/삭제/복구 시점에만 바뀌는 값 (기사 ID와 순서, 제목·출처·URL·요약·게시일, 다음 커서, 전체 건수)
 * <br>
 * 담지 않는 것:
 * <ul>
 *   <li>viewedByMe - 사용자별 데이터. 공용 캐시에 넣으면 다른 사용자에게 노출된다.</li>
 *   <li>commentCount, viewCount - 사용자 행동으로 수시로 바뀌는 값. 요청마다 PK IN 조회로 합친다.</li>
 * </ul>
 * 캐시된 객체가 호출자에 의해 수정되지 않도록 record + {@link List#copyOf}로 불변으로 만든다.
 * (Caffeine 같은 로컬 캐시는 같은 참조를 돌려주므로 특히 중요하다.)
 */
public record ArticleListSnapshot(
    List<Item> items,
    Instant nextCursor,   // publishDate 정렬만 캐시하므로 커서 타입은 Instant 로 고정
    Instant nextAfter,
    long totalElements,
    boolean hasNext
) {

    public ArticleListSnapshot {
        items = List.copyOf(items);
    }

    public record Item(
        UUID id,
        String source,
        String sourceUrl,
        String title,
        Instant publishDate,
        String summary
    ) {

    }
}
