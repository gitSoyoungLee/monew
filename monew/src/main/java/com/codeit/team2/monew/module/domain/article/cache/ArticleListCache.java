package com.codeit.team2.monew.module.domain.article.cache;

import com.codeit.team2.monew.config.cache.ArticleListCacheProperties;
import com.codeit.team2.monew.module.domain.article.dto.request.ArticleOrderBy;
import com.codeit.team2.monew.module.domain.article.dto.request.CursorPageRequestArticleDto;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort.Direction;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 기사 목록 캐시의 진입점.
 * <ul>
 *   <li>캐시 대상 판단: 프론트 기본 요청(publishDate DESC, 필터·커서 없음)의 첫 페이지만</li>
 *   <li>조회: 버전 조회 → {@link ArticleListSnapshotLoader#loadFirstPage} (@Cacheable)</li>
 *   <li>캐시 저장소 장애: 버전 조회 실패 시 캐시를 건너뛰고 DB 에서 바로 만든다</li>
 *   <li>무효화: 버전 증가 (트랜잭션 안이면 커밋 이후)</li>
 * </ul>
 */
@Slf4j
@Component
public class ArticleListCache {

    private final ArticleListCacheProperties properties;
    private final ArticleListCacheVersion version;
    private final ArticleListSnapshotLoader loader;

    public ArticleListCache(ArticleListCacheProperties properties,
        ArticleListCacheVersion version, ArticleListSnapshotLoader loader) {
        this.properties = properties;
        this.version = version;
        this.loader = loader;
    }

    public boolean isEnabled() {
        return properties.type() != ArticleListCacheProperties.Type.NONE;
    }

    /**
     * 캐시 대상인지 판단한다. 정렬·필터 조합은 사실상 무한하고 commentCount/viewCount 정렬은 순서 자체가
     * 사용자 행동으로 계속 바뀌므로, 조회가 몰리는 기본 조건의 첫 페이지만 캐시한다.
     */
    public boolean isCacheable(CursorPageRequestArticleDto request) {
        return isEnabled()
            && request.orderBy() == ArticleOrderBy.publishDate
            && request.direction() == Direction.DESC
            && request.cursor() == null
            && request.after() == null
            && (request.keyword() == null || request.keyword().isBlank())
            && request.interestId() == null
            && (request.sourceIn() == null || request.sourceIn().isEmpty())
            && request.publishDateFrom() == null
            && request.publishDateTo() == null;
    }

    public ArticleListSnapshot getFirstPage(int limit) {
        long start = System.nanoTime();
        long currentVersion;
        try {
            currentVersion = version.current();
        } catch (RuntimeException e) {
            // 캐시 저장소 장애: 캐시를 건너뛰고 DB 조회로 응답한다.
            log.warn("ArticleListCache: version lookup failed, bypass cache. cause={}",
                e.toString());
            ArticleListSnapshot snapshot = loader.loadFromDb(limit);
            logResult("BYPASS", -1, limit, start);
            return snapshot;
        }

        ArticleListSnapshotLoader.consumeLoadedFlag(); // 이전 값 초기화
        ArticleListSnapshot snapshot = loader.loadFirstPage(currentVersion, limit);
        boolean miss = ArticleListSnapshotLoader.consumeLoadedFlag();
        logResult(miss ? "MISS" : "HIT", currentVersion, limit, start);
        return snapshot;
    }

    /**
     * 기사 삭제·복구 등 요청 경로의 무효화. 트랜잭션 안에서 호출되면 커밋 이후에 버전을 올린다.
     * (커밋 전에 올리면 다른 요청이 새 버전 키에 커밋 전 데이터를 채울 수 있다.)
     */
    public void invalidate(String reason) {
        if (!isEnabled()) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        incrementVersion(reason);
                    }
                });
        } else {
            incrementVersion(reason);
        }
    }

    /**
     * 배치 완료 시점의 무효화 + 기본 limit 미리 채우기(warm-up).
     * warm-up 으로 배치 직후 첫 요청들이 동시에 DB 를 치는 현상(cache stampede)을 줄인다.
     */
    public void invalidateAndWarmUp(String reason) {
        if (!isEnabled()) {
            return;
        }
        Long newVersion = incrementVersion(reason);
        if (newVersion == null) {
            return;
        }
        for (Integer limit : properties.warmUpLimits()) {
            try {
                loader.loadFirstPage(newVersion, limit);
                ArticleListSnapshotLoader.consumeLoadedFlag();
            } catch (RuntimeException e) {
                log.warn("ArticleListCache: warm-up failed. limit={}, cause={}", limit,
                    e.toString());
            }
        }
    }

    private Long incrementVersion(String reason) {
        try {
            long newVersion = version.increment();
            log.info("ArticleListCache: invalidated. reason={}, newVersion={}", reason,
                newVersion);
            return newVersion;
        } catch (RuntimeException e) {
            // 무효화 실패: TTL(안전장치)이 지나면 자연히 갱신된다.
            log.error("ArticleListCache: invalidation failed. reason={}, cause={}", reason,
                e.toString());
            return null;
        }
    }

    private void logResult(String result, long currentVersion, int limit, long startNanos) {
        log.info("ArticleListCache: result={}, version={}, limit={}, cacheLayerTime={}(ms)",
            result, currentVersion, limit,
            String.format("%.3f", (System.nanoTime() - startNanos) / 1_000_000.0));
    }
}
