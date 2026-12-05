package com.codeit.team2.monew.module.domain.article.cache;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Redis 에 버전을 저장한다. 모든 서버가 같은 키를 보므로 배치를 실행한 서버 한 곳에서 INCR 하면
 * 다른 서버의 캐시도 함께 무효화된다.
 */
@RequiredArgsConstructor
public class RedisArticleListCacheVersion implements ArticleListCacheVersion {

    public static final String VERSION_KEY = "monew:article-list:version";

    private final StringRedisTemplate redisTemplate;

    @Override
    public long current() {
        String value = redisTemplate.opsForValue().get(VERSION_KEY);
        return value == null ? 0L : Long.parseLong(value);
    }

    @Override
    public long increment() {
        Long value = redisTemplate.opsForValue().increment(VERSION_KEY);
        return value == null ? 0L : value;
    }
}
