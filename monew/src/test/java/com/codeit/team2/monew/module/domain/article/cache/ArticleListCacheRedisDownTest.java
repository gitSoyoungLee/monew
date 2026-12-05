package com.codeit.team2.monew.module.domain.article.cache;

import static com.codeit.team2.monew.module.domain.article.cache.ArticleListCacheTestSupport.cleanDb;
import static com.codeit.team2.monew.module.domain.article.cache.ArticleListCacheTestSupport.findArticle;
import static com.codeit.team2.monew.module.domain.article.cache.ArticleListCacheTestSupport.insertArticle;
import static com.codeit.team2.monew.module.domain.article.cache.ArticleListCacheTestSupport.insertUser;
import static com.codeit.team2.monew.module.domain.article.cache.ArticleListCacheTestSupport.insertView;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

/**
 * Redis 장애 시 기사 목록 API 가 DB 조회로 정상 응답하는지 검증한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("test-postgre")
@Tag("integration")
class ArticleListCacheRedisDownTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16")
        .withDatabaseName("monew").withUsername("test").withPassword("testpw")
        // 운영과 같은 DDL(src/main/resources/schema.sql) + Spring Batch 메타 테이블로 초기화
        .withCopyFileToContainer(MountableFile.forHostPath("src/main/resources/schema.sql"),
            "/docker-entrypoint-initdb.d/01-schema.sql")
        .withCopyFileToContainer(MountableFile.forClasspathResource("schema-batch-postgres.sql"),
            "/docker-entrypoint-initdb.d/02-batch.sql");

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine")
        .withExposedPorts(6379);

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.jpa.properties.hibernate.dialect",
            () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        registry.add("spring.data.redis.timeout", () -> "200ms");
        registry.add("spring.data.redis.connect-timeout", () -> "200ms");
        registry.add("monew.cache.article-list.type", () -> "redis");
        ArticleListCacheTestSupport.addCommonProperties(registry);
    }

    @Autowired
    MockMvc mockMvc;
    @Autowired
    ObjectMapper objectMapper;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    @DisplayName("Redis 가 내려가도 목록 API 는 DB 조회로 200 응답하고, 사용자별 값과 최신 데이터가 정확하다")
    void redisDown_fallsBackToDb() throws Exception {
        cleanDb(jdbc);
        UUID user = insertUser(jdbc, "user");
        UUID article1 = insertArticle(jdbc, "a1", Instant.now().minusSeconds(60));
        insertView(jdbc, user, article1);

        // Redis 정상: 캐시 저장
        JsonNode cached = request(user);
        assertThat(cached.get("totalElements").asLong()).isEqualTo(1);

        // Redis 장애 발생
        redis.stop();

        // 장애 중 DB 에 새 기사가 들어옴 (무효화는 실패하지만 우회 경로는 DB 를 직접 읽는다)
        UUID article2 = insertArticle(jdbc, "a2", Instant.now());

        long start = System.nanoTime();
        JsonNode duringOutage = request(user);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(duringOutage.get("totalElements").asLong()).isEqualTo(2);
        assertThat(findArticle(duringOutage, article1).get("viewedByMe").asBoolean()).isTrue();
        assertThat(findArticle(duringOutage, article2).get("viewedByMe").asBoolean()).isFalse();
        // Redis 명령 timeout(60s 기본값)에 묶이지 않는다
        assertThat(elapsedMs).isLessThan(2_000);

        // 장애 중 무효화(기사 삭제)도 예외 없이 처리된다
        mockMvc.perform(delete("/api/articles/{id}/hard", article2)
                .header("Monew-Request-User-Id", user.toString()))
            .andExpect(status().isNoContent());
        JsonNode afterDelete = request(user);
        assertThat(findArticle(afterDelete, article2)).isNull();
    }

    private JsonNode request(UUID user) throws Exception {
        String body = mockMvc.perform(get("/api/articles")
                .header("Monew-Request-User-Id", user.toString())
                .param("orderBy", "publishDate").param("direction", "DESC").param("limit", "50"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }
}
