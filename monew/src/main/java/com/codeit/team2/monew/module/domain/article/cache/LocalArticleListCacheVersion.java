package com.codeit.team2.monew.module.domain.article.cache;

import java.util.concurrent.atomic.AtomicLong;

/**
 * JVM 메모리에 버전을 저장한다 (Caffeine 비교 측정용 / 캐시 미적용 시).
 * <p>
 * 한계: 서버가 여러 대면 배치를 실행한 서버의 버전만 올라간다. 다른 서버의 로컬 캐시는 TTL 까지 stale 하다.
 */
public class LocalArticleListCacheVersion implements ArticleListCacheVersion {

    private final AtomicLong version = new AtomicLong();

    @Override
    public long current() {
        return version.get();
    }

    @Override
    public long increment() {
        return version.incrementAndGet();
    }
}
