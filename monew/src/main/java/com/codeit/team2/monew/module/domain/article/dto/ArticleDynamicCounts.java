package com.codeit.team2.monew.module.domain.article.dto;

import java.util.UUID;

/**
 * 캐시하지 않고 요청마다 조회하는 기사별 값 (사용자 행동으로 수시로 바뀜).
 */
public record ArticleDynamicCounts(UUID articleId, Long viewCount, Long commentCount) {

}
