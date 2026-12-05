package com.codeit.team2.monew.module.domain.article.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.codeit.team2.monew.config.cache.ArticleListCacheConfig;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.SerializationException;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

/**
 * 캐시 적용 시 흔한 함정 3가지를 실제로 재현/확인한다.
 */
@SpringJUnitConfig(ArticleListCachePitfallTest.SelfInvocationConfig.class)
class ArticleListCachePitfallTest {

    private static ArticleListSnapshot sampleSnapshot() {
        Instant publishDate = Instant.parse("2025-04-06T15:04:05.123Z");
        return new ArticleListSnapshot(
            List.of(new ArticleListSnapshot.Item(UUID.randomUUID(), "NAVER", "https://a",
                "title", publishDate, "summary")),
            publishDate, Instant.parse("2025-04-06T15:05:00Z"), 10_000L, true);
    }

    // ---- 1. 직렬화 ----

    @Test
    @DisplayName("함정: JavaTimeModule 없는 기본 GenericJackson2JsonRedisSerializer 는 Instant 직렬화에 실패한다")
    void defaultGenericSerializer_failsOnInstant() {
        GenericJackson2JsonRedisSerializer serializer = new GenericJackson2JsonRedisSerializer();
        assertThatThrownBy(() -> serializer.serialize(sampleSnapshot()))
            .isInstanceOf(SerializationException.class)
            .hasMessageContaining("java.time.Instant");
    }

    @Test
    @DisplayName("적용한 전용 직렬화기는 Instant 를 포함한 스냅샷을 손실 없이 왕복한다")
    void snapshotSerializer_roundTrip() {
        Jackson2JsonRedisSerializer<ArticleListSnapshot> serializer =
            ArticleListCacheConfig.articleListSnapshotSerializer();
        ArticleListSnapshot original = sampleSnapshot();

        byte[] bytes = serializer.serialize(original);
        ArticleListSnapshot restored = serializer.deserialize(bytes);

        assertThat(restored).isEqualTo(original);
        // ISO-8601 문자열로 저장 (사람이 읽을 수 있고 타입 정보(@class)가 박히지 않음)
        assertThat(new String(bytes)).contains("2025-04-06T15:04:05.123Z")
            .doesNotContain("@class");
    }

    // ---- 2. 캐시된 객체 수정 ----

    @Test
    @DisplayName("캐시 스냅샷은 불변이다: 목록 수정 시도는 예외, 원본 리스트를 바꿔도 스냅샷은 그대로")
    void snapshot_isImmutable() {
        List<ArticleListSnapshot.Item> source = new ArrayList<>(sampleSnapshot().items());
        ArticleListSnapshot snapshot = new ArticleListSnapshot(source, null, null, 1, false);

        source.clear();
        assertThat(snapshot.items()).hasSize(1);
        assertThatThrownBy(() -> snapshot.items().add(null))
            .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snapshot.items().remove(0))
            .isInstanceOf(UnsupportedOperationException.class);
    }

    // ---- 3. @Cacheable 자기 호출 ----

    @Autowired
    CountingService countingService;

    @Test
    @DisplayName("함정: 같은 빈 내부에서 @Cacheable 메서드를 호출하면 프록시를 거치지 않아 캐시되지 않는다")
    void selfInvocation_bypassesCache() {
        countingService.reset();

        countingService.callCachedInternally("k");
        countingService.callCachedInternally("k");
        assertThat(countingService.callCount()).isEqualTo(2); // 매번 실제 실행 = 캐시 미적용

        countingService.cached("k2");
        countingService.cached("k2");
        assertThat(countingService.callCount()).isEqualTo(3); // 외부 호출은 두 번째부터 캐시 적중
    }

    @Configuration
    @EnableCaching
    static class SelfInvocationConfig {

        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager("pitfall");
        }

        @Bean
        CountingService countingService() {
            return new CountingService();
        }
    }

    static class CountingService {

        // 주의: CGLIB 프록시 객체의 필드를 직접 읽으면 프록시 자신의 (초기화되지 않은) 필드가 읽힌다.
        // 반드시 메서드를 통해 접근한다. (프록시 기반 AOP 의 또 다른 함정)
        private final AtomicInteger calls = new AtomicInteger();

        public int callCount() {
            return calls.get();
        }

        public void reset() {
            calls.set(0);
        }

        @Cacheable("pitfall")
        public String cached(String key) {
            calls.incrementAndGet();
            return key;
        }

        public String callCachedInternally(String key) {
            return cached(key); // this.cached(...) -> 프록시 우회
        }
    }
}
