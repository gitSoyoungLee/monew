package com.codeit.team2.monew.module.domain.article.cache;

import static com.codeit.team2.monew.module.domain.article.cache.ArticleListCacheTestSupport.cleanDb;
import static com.codeit.team2.monew.module.domain.article.cache.ArticleListCacheTestSupport.findArticle;
import static com.codeit.team2.monew.module.domain.article.cache.ArticleListCacheTestSupport.getDefaultList;
import static com.codeit.team2.monew.module.domain.article.cache.ArticleListCacheTestSupport.insertArticle;
import static com.codeit.team2.monew.module.domain.article.cache.ArticleListCacheTestSupport.insertComment;
import static com.codeit.team2.monew.module.domain.article.cache.ArticleListCacheTestSupport.insertUser;
import static com.codeit.team2.monew.module.domain.article.cache.ArticleListCacheTestSupport.insertView;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.codeit.team2.monew.module.domain.article.batch.rss.KeywordCache;
import com.codeit.team2.monew.module.domain.article.entity.Article;
import com.codeit.team2.monew.module.domain.article.external.NaverApiNewsClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

/**
 * 기사 목록 캐시 정합성 테스트 (실제 PostgreSQL + Redis).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("test-postgre")
@Tag("integration")
class ArticleListCacheIntegrationTest {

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
        registry.add("monew.cache.article-list.warm-up-limits", () -> "50");
    }

    private static final String CACHE_KEY_PATTERN = "monew:articleListFirstPage::*";

    @Autowired
    MockMvc mockMvc;
    @Autowired
    ObjectMapper objectMapper;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    StringRedisTemplate redisTemplate;
    @Autowired
    JobLauncher jobLauncher;
    @Autowired
    @Qualifier("articleBatchJob")
    Job articleBatchJob;
    @Autowired
    KeywordCache keywordCache;

    @MockitoBean
    NaverApiNewsClient naverApiNewsClient; // 외부 API 대신 배치가 수집할 기사를 돌려준다

    Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

    @BeforeEach
    void setUp() {
        cleanDb(jdbc);
        redisTemplate.getConnectionFactory().getConnection().serverCommands().flushAll();
    }

    @Test
    @DisplayName("사용자 A 의 조회 여부가 공용 캐시를 거쳐 사용자 B 의 응답에 섞이지 않는다")
    void viewedByMe_isNotSharedAcrossUsers() throws Exception {
        UUID userA = insertUser(jdbc, "userA");
        UUID userB = insertUser(jdbc, "userB");
        UUID article1 = insertArticle(jdbc, "article-1", now.minusSeconds(30));
        UUID article2 = insertArticle(jdbc, "article-2", now.minusSeconds(20));
        insertView(jdbc, userA, article1);
        insertView(jdbc, userB, article2);

        // A 가 먼저 요청 -> 캐시 미스, 스냅샷 저장
        JsonNode pageA1 = getDefaultList(mockMvc, objectMapper, userA);
        assertThat(redisTemplate.keys(CACHE_KEY_PATTERN)).hasSize(1);

        // 캐시 값 자체에 사용자별 필드가 없어야 한다
        String cachedJson = redisTemplate.opsForValue()
            .get(redisTemplate.keys(CACHE_KEY_PATTERN).iterator().next());
        assertThat(cachedJson).doesNotContain("viewedByMe").doesNotContain(userA.toString());

        // B 요청 -> 캐시 적중이지만 B 자신의 조회 여부만 보여야 한다
        JsonNode pageB = getDefaultList(mockMvc, objectMapper, userB);
        JsonNode pageA2 = getDefaultList(mockMvc, objectMapper, userA);

        assertThat(findArticle(pageA1, article1).get("viewedByMe").asBoolean()).isTrue();
        assertThat(findArticle(pageA1, article2).get("viewedByMe").asBoolean()).isFalse();

        assertThat(findArticle(pageB, article1).get("viewedByMe").asBoolean()).isFalse();
        assertThat(findArticle(pageB, article2).get("viewedByMe").asBoolean()).isTrue();

        assertThat(findArticle(pageA2, article1).get("viewedByMe").asBoolean()).isTrue();
        assertThat(findArticle(pageA2, article2).get("viewedByMe").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("캐시 적중 시에도 댓글 수와 조회수는 최신 값이다 (캐시에 넣지 않고 따로 조회)")
    void dynamicCounts_areFreshOnCacheHit() throws Exception {
        UUID user = insertUser(jdbc, "user");
        UUID article = insertArticle(jdbc, "article", now.minusSeconds(10));

        JsonNode before = getDefaultList(mockMvc, objectMapper, user); // 캐시 저장
        assertThat(findArticle(before, article).get("commentCount").asLong()).isZero();
        assertThat(findArticle(before, article).get("viewCount").asLong()).isZero();

        insertComment(jdbc, user, article);
        insertComment(jdbc, user, article);
        jdbc.update("UPDATE articles SET view_count = 7 WHERE id = ?", article);

        JsonNode after = getDefaultList(mockMvc, objectMapper, user); // 캐시 적중
        assertThat(findArticle(after, article).get("commentCount").asLong()).isEqualTo(2);
        assertThat(findArticle(after, article).get("viewCount").asLong()).isEqualTo(7);
    }

    @Test
    @DisplayName("대조군: 배치를 거치지 않고 DB 에 직접 넣은 기사는 무효화 전까지 캐시된 목록에 보이지 않는다")
    void directInsertWithoutInvalidation_isNotVisible() throws Exception {
        UUID user = insertUser(jdbc, "user");
        insertArticle(jdbc, "old", now.minusSeconds(60));
        getDefaultList(mockMvc, objectMapper, user); // 캐시 저장

        UUID sneaky = insertArticle(jdbc, "sneaky", now);
        JsonNode page = getDefaultList(mockMvc, objectMapper, user);

        // 캐시가 실제로 동작하고 있다는 증거 (그래서 무효화가 필요하다)
        assertThat(findArticle(page, sneaky)).isNull();
        assertThat(page.get("totalElements").asLong()).isEqualTo(1);
    }

    @Test
    @DisplayName("배치가 새 기사를 저장하고 끝나면 캐시가 무효화되어 목록에 새 기사가 반영된다")
    void batchCompletion_invalidatesCache() throws Exception {
        UUID user = insertUser(jdbc, "user");
        UUID oldArticle = insertArticle(jdbc, "old", now.minusSeconds(3600));
        prepareKeyword("AI");

        JsonNode before = getDefaultList(mockMvc, objectMapper, user); // 캐시 저장 (v0)
        assertThat(before.get("totalElements").asLong()).isEqualTo(1);

        String newUrl = "https://news.test/batch-" + UUID.randomUUID();
        given(naverApiNewsClient.fetchArticles(any())).willReturn(List.of(
            new Article("AI 새 기사", "NAVER", newUrl, "batch summary", new HashSet<>(), 0L, now,
                false, null)));

        JobExecution execution = jobLauncher.run(articleBatchJob, new JobParametersBuilder()
            .addLong("ts", System.nanoTime()).toJobParameters());
        assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);

        // 버전이 올라가고, 새 버전의 기본 페이지가 미리 채워져 있다(warm-up)
        assertThat(redisTemplate.opsForValue().get(RedisArticleListCacheVersion.VERSION_KEY))
            .isEqualTo("1");
        assertThat(redisTemplate.keys("monew:articleListFirstPage::v1:limit=50")).hasSize(1);

        JsonNode after = getDefaultList(mockMvc, objectMapper, user);
        assertThat(after.get("totalElements").asLong()).isEqualTo(2);
        assertThat(after.get("content").get(0).get("sourceUrl").asText()).isEqualTo(newUrl);
        assertThat(findArticle(after, oldArticle)).isNotNull();
    }

    @Test
    @DisplayName("기사를 삭제하면 캐시가 무효화되어 목록에서 빠진다")
    void hardDelete_invalidatesCache() throws Exception {
        UUID user = insertUser(jdbc, "user");
        UUID keep = insertArticle(jdbc, "keep", now.minusSeconds(20));
        UUID remove = insertArticle(jdbc, "remove", now.minusSeconds(10));

        JsonNode before = getDefaultList(mockMvc, objectMapper, user);
        assertThat(findArticle(before, remove)).isNotNull();

        mockMvc.perform(delete("/api/articles/{id}/hard", remove)
                .header("Monew-Request-User-Id", user.toString()))
            .andExpect(status().isNoContent());

        JsonNode after = getDefaultList(mockMvc, objectMapper, user);
        assertThat(findArticle(after, remove)).isNull();
        assertThat(findArticle(after, keep)).isNotNull();
        assertThat(after.get("totalElements").asLong()).isEqualTo(1);
    }

    @Test
    @DisplayName("캐시 대상이 아닌 요청(필터/다른 정렬)은 캐시에 저장되지 않는다")
    void nonDefaultRequest_isNotCached() throws Exception {
        UUID user = insertUser(jdbc, "user");
        insertArticle(jdbc, "a", now);

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/articles")
                .header("Monew-Request-User-Id", user.toString())
                .param("orderBy", "viewCount").param("direction", "DESC").param("limit", "50"))
            .andExpect(status().isOk());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/articles")
                .header("Monew-Request-User-Id", user.toString())
                .param("keyword", "a")
                .param("orderBy", "publishDate").param("direction", "DESC").param("limit", "50"))
            .andExpect(status().isOk());

        assertThat(redisTemplate.keys(CACHE_KEY_PATTERN)).isEmpty();
    }

    private void prepareKeyword(String keyword) {
        UUID keywordId = UUID.randomUUID();
        UUID interestId = UUID.randomUUID();
        jdbc.update("INSERT INTO keywords (id, name, created_at, updated_at) "
            + "VALUES (?, ?, now(), now())", keywordId,
            keyword);
        jdbc.update("INSERT INTO interests (id, name, subscriber_count, created_at) "
            + "VALUES (?, ?, 0, now())", interestId, keyword + " 관심사");
        jdbc.update("INSERT INTO interest_keywords (id, interest_id, keyword_id, created_at) "
            + "VALUES (?, ?, ?, now())", UUID.randomUUID(), interestId, keywordId);
        keywordCache.refresh();
    }
}
