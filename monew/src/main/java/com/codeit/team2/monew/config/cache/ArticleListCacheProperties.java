package com.codeit.team2.monew.config.cache;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * monew.cache.article-list.*
 *
 * @param type          redis | caffeine | none
 * @param ttl           안전장치 TTL (무효화 실패 시 stale 데이터가 남는 상한)
 * @param warmUpLimits  배치 완료 후 미리 채워둘 limit 목록
 */
@ConfigurationProperties("monew.cache.article-list")
public record ArticleListCacheProperties(
    Type type,
    Duration ttl,
    List<Integer> warmUpLimits
) {

    public ArticleListCacheProperties {
        type = type == null ? Type.NONE : type;
        ttl = ttl == null ? Duration.ofHours(1) : ttl;
        warmUpLimits = warmUpLimits == null ? List.of() : List.copyOf(warmUpLimits);
    }

    public enum Type {
        REDIS, CAFFEINE, NONE
    }
}
