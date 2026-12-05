package com.codeit.team2.monew.module.domain.article.cache;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * 캐시 통합 테스트 공용 헬퍼 (JDBC 로 데이터를 직접 넣고 MockMvc 로 목록 API 를 호출한다).
 */
final class ArticleListCacheTestSupport {

    private ArticleListCacheTestSupport() {
    }

    static void addCommonProperties(
        org.springframework.test.context.DynamicPropertyRegistry registry) {
        registry.add("news.naver.client-id", () -> "test");
        registry.add("news.naver.client-secret", () -> "test");
    }

    static void cleanDb(JdbcTemplate jdbc) {
        jdbc.execute("TRUNCATE TABLE comment_likes, comments, notifications, article_views, "
            + "article_interests, subscriptions, interest_keywords, articles, users, interests, "
            + "keywords CASCADE");
    }

    static UUID insertUser(JdbcTemplate jdbc, String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, email, nickname, password, deleted, created_at, updated_at) "
                + "VALUES (?, ?, ?, 'pw', false, now(), now())",
            id, name + "@test.com", name);
        return id;
    }

    static UUID insertArticle(JdbcTemplate jdbc, String title, Instant publishedDate) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO articles (id, title, source, source_url, summary, view_count, "
                + "published_date, deleted, created_at, updated_at) VALUES (?, ?, 'NAVER', ?, 'summary', "
                + "0, ?, false, now(), now())",
            id, title, "https://news.test/" + id, Timestamp.from(publishedDate));
        return id;
    }

    static void insertView(JdbcTemplate jdbc, UUID userId, UUID articleId) {
        jdbc.update("INSERT INTO article_views (id, user_id, article_id, viewed_at, created_at, "
            + "updated_at) VALUES (?, ?, ?, now(), now(), now())", UUID.randomUUID(), userId, articleId);
    }

    static void insertComment(JdbcTemplate jdbc, UUID userId, UUID articleId) {
        jdbc.update("INSERT INTO comments (id, user_id, article_id, content, like_count, deleted, "
            + "created_at, updated_at) VALUES (?, ?, ?, 'c', 0, false, now(), now())", UUID.randomUUID(), userId,
            articleId);
    }

    /**
     * 프론트 기본 요청 (publishDate DESC, limit 50, 필터·커서 없음) = 캐시 대상
     */
    static JsonNode getDefaultList(MockMvc mockMvc, ObjectMapper om, UUID userId)
        throws Exception {
        String body = mockMvc.perform(MockMvcRequestBuilders.get("/api/articles")
                .header("Monew-Request-User-Id", userId.toString())
                .param("orderBy", "publishDate")
                .param("direction", "DESC")
                .param("limit", "50"))
            .andReturn().getResponse().getContentAsString();
        return om.readTree(body);
    }

    static JsonNode findArticle(JsonNode page, UUID articleId) {
        for (JsonNode node : page.get("content")) {
            if (node.get("id").asText().equals(articleId.toString())) {
                return node;
            }
        }
        return null;
    }
}
