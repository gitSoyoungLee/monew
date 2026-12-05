package com.codeit.team2.monew.module.domain.article.cache;

import com.codeit.team2.monew.module.domain.article.dto.request.ArticleOrderBy;
import com.codeit.team2.monew.module.domain.article.dto.request.CursorPageRequestArticleDto;
import com.codeit.team2.monew.module.domain.article.entity.Article;
import com.codeit.team2.monew.module.domain.article.repository.ArticleRepository;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.Sort.Direction;
import org.springframework.stereotype.Component;

/**
 * 기본 조건(publishDate DESC, 필터·커서 없음) 첫 페이지 스냅샷을 DB 에서 만든다.
 * <p>
 * {@link Cacheable} 은 프록시 기반이라 같은 빈 내부에서 호출(self-invocation)하면 캐시가 적용되지 않는다.
 * 그래서 캐시 대상 메서드를 이 별도 빈에 두고 {@link ArticleListCache} 가 외부에서 호출한다.
 */
@Component
@RequiredArgsConstructor
public class ArticleListSnapshotLoader {

    public static final String CACHE_NAME = "articleListFirstPage";

    // 이번 호출에서 실제로 DB 를 읽었는지(= 캐시 미스) 표시. 측정 로그용.
    private static final ThreadLocal<Boolean> LOADED_FROM_DB = ThreadLocal.withInitial(() -> false);

    private final ArticleRepository articleRepository;

    @Cacheable(cacheNames = CACHE_NAME, key = "'v' + #version + ':limit=' + #limit")
    public ArticleListSnapshot loadFirstPage(long version, int limit) {
        LOADED_FROM_DB.set(true);
        return loadFromDb(limit);
    }

    /**
     * 캐시를 거치지 않고 DB 에서 바로 만든다 (캐시 저장소 장애 시 우회 경로).
     */
    public ArticleListSnapshot loadFromDb(int limit) {
        CursorPageRequestArticleDto request = defaultFirstPageRequest(limit);
        Slice<Article> slice = articleRepository.findWithCursor(request);
        List<Article> articles = slice.getContent();

        List<ArticleListSnapshot.Item> items = articles.stream()
            .map(a -> new ArticleListSnapshot.Item(a.getId(), a.getSource(), a.getSourceUrl(),
                a.getTitle(), a.getPublishedDate(), a.getSummary()))
            .toList();

        long totalElements = articleRepository.countFilteredTotalElements(null, null, null, null,
            null);

        boolean hasNext = slice.hasNext();
        Instant nextCursor = null;
        Instant nextAfter = null;
        if (hasNext && !articles.isEmpty()) {
            Article last = articles.get(articles.size() - 1);
            nextCursor = last.getPublishedDate();
            nextAfter = last.getCreatedAt();
        }
        return new ArticleListSnapshot(items, nextCursor, nextAfter, totalElements, hasNext);
    }

    /**
     * 직전 호출이 DB 를 읽었는지 반환하고 표시를 초기화한다.
     */
    static boolean consumeLoadedFlag() {
        boolean loaded = LOADED_FROM_DB.get();
        LOADED_FROM_DB.remove();
        return loaded;
    }

    static CursorPageRequestArticleDto defaultFirstPageRequest(int limit) {
        return new CursorPageRequestArticleDto(null, null, null, null, null,
            ArticleOrderBy.publishDate, Direction.DESC, null, null, limit);
    }
}
