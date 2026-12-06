-- 운영 DB(spring.sql.init.mode=never)에 수동 적용하는 마이그레이션.
-- 신규 환경은 src/main/resources/schema.sql 에 같은 인덱스가 포함되어 있다.
--
-- 목적: 기사 목록 조회 시 기사별 댓글 수 집계 쿼리
--   SELECT c.article_id, count(c.id) FROM comments c
--   WHERE c.article_id IN (:ids) AND c.deleted = false GROUP BY c.article_id
-- 가 comments 전체를 Seq Scan 하던 것을 Index Scan 으로 바꾼다.
-- 근거와 측정: docs/cache-experiment.md 10장, perf/results/explain-comments-index.txt
--
-- CONCURRENTLY: 운영 중 comments 쓰기를 막지 않도록 한다 (트랜잭션 블록 안에서는 실행 불가하므로 단독 실행).
-- 실패 시 INVALID 인덱스가 남을 수 있으니 DROP INDEX CONCURRENTLY 후 재실행.
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_comments_article_id ON comments (article_id);
ANALYZE comments;
