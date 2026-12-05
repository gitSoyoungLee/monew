package com.codeit.team2.monew.config.cache;

import com.codeit.team2.monew.module.domain.article.cache.ArticleListCacheVersion;
import com.codeit.team2.monew.module.domain.article.cache.ArticleListSnapshot;
import com.codeit.team2.monew.module.domain.article.cache.ArticleListSnapshotLoader;
import com.codeit.team2.monew.module.domain.article.cache.LocalArticleListCacheVersion;
import com.codeit.team2.monew.module.domain.article.cache.RedisArticleListCacheVersion;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.ClientOptions.DisconnectedBehavior;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.TimeoutOptions;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.data.redis.LettuceClientConfigurationBuilderCustomizer;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.support.NoOpCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;

@Slf4j
@Configuration
@EnableCaching
@EnableConfigurationProperties(ArticleListCacheProperties.class)
public class ArticleListCacheConfig implements CachingConfigurer {

    @Bean
    public CacheManager cacheManager(ArticleListCacheProperties properties,
        ObjectProvider<RedisConnectionFactory> connectionFactory) {
        return switch (properties.type()) {
            case REDIS -> RedisCacheManager.builder(connectionFactory.getObject())
                .withCacheConfiguration(ArticleListSnapshotLoader.CACHE_NAME,
                    RedisCacheConfiguration.defaultCacheConfig()
                        .entryTtl(properties.ttl())
                        .disableCachingNullValues()
                        .prefixCacheNameWith("monew:")
                        .serializeValuesWith(
                            SerializationPair.fromSerializer(articleListSnapshotSerializer())))
                .build();
            case CAFFEINE -> {
                CaffeineCacheManager manager = new CaffeineCacheManager(
                    ArticleListSnapshotLoader.CACHE_NAME);
                manager.setCaffeine(Caffeine.newBuilder()
                    .expireAfterWrite(properties.ttl())
                    .maximumSize(100));
                yield manager;
            }
            case NONE -> new NoOpCacheManager();
        };
    }

    @Bean
    public ArticleListCacheVersion articleListCacheVersion(ArticleListCacheProperties properties,
        ObjectProvider<StringRedisTemplate> redisTemplate) {
        if (properties.type() == ArticleListCacheProperties.Type.REDIS) {
            return new RedisArticleListCacheVersion(redisTemplate.getObject());
        }
        return new LocalArticleListCacheVersion();
    }

    /**
     * 스냅샷 전용 직렬화기.
     * <p>
     * GenericJackson2JsonRedisSerializer 의 기본 ObjectMapper 는 JavaTimeModule 을 등록하지 않아
     * Instant/LocalDateTime 직렬화에 실패한다. 또한 타입 정보(@class)를 JSON 에 박아 클래스 이동·이름 변경에
     * 취약하다. 그래서 대상 타입이 고정된 Jackson2JsonRedisSerializer + JavaTimeModule 을 쓴다.
     * (애플리케이션 ObjectMapper 와 분리해 spring.jackson.* 설정 변경이 캐시 포맷에 영향을 주지 않게 한다.)
     */
    public static Jackson2JsonRedisSerializer<ArticleListSnapshot> articleListSnapshotSerializer() {
        ObjectMapper mapper = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();
        return new Jackson2JsonRedisSerializer<>(mapper, ArticleListSnapshot.class);
    }

    /**
     * Redis 연결이 끊긴 동안 명령을 큐에 쌓아두지 않고(기본 동작) 즉시 실패시켜, 장애 시 요청이 timeout 만큼
     * 묶이지 않고 바로 DB 조회로 우회하도록 한다. 연결 timeout 설정(spring.data.redis.connect-timeout)은 유지한다.
     */
    @Bean
    public LettuceClientConfigurationBuilderCustomizer articleListCacheLettuceCustomizer(
        RedisProperties redisProperties) {
        Duration connectTimeout = redisProperties.getConnectTimeout() != null
            ? redisProperties.getConnectTimeout() : Duration.ofSeconds(10);
        return builder -> builder.clientOptions(ClientOptions.builder()
            .disconnectedBehavior(DisconnectedBehavior.REJECT_COMMANDS)
            .socketOptions(SocketOptions.builder().connectTimeout(connectTimeout).build())
            .timeoutOptions(TimeoutOptions.enabled())
            .build());
    }

    /**
     * 캐시 get/put 실패를 예외로 전파하지 않는다. get 실패는 미스로 간주되어 DB 를 조회하고, put 실패는 무시한다.
     */
    @Override
    public CacheErrorHandler errorHandler() {
        return new CacheErrorHandler() {
            @Override
            public void handleCacheGetError(RuntimeException e, Cache cache, Object key) {
                log.warn("Cache get failed. cache={}, key={}, cause={}", cache.getName(), key,
                    e.toString());
            }

            @Override
            public void handleCachePutError(RuntimeException e, Cache cache, Object key,
                Object value) {
                log.warn("Cache put failed. cache={}, key={}, cause={}", cache.getName(), key,
                    e.toString());
            }

            @Override
            public void handleCacheEvictError(RuntimeException e, Cache cache, Object key) {
                log.warn("Cache evict failed. cache={}, key={}, cause={}", cache.getName(), key,
                    e.toString());
            }

            @Override
            public void handleCacheClearError(RuntimeException e, Cache cache) {
                log.warn("Cache clear failed. cache={}, cause={}", cache.getName(), e.toString());
            }
        };
    }
}
