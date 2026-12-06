-- 운영 DB(spring.sql.init.mode=never)에 수동 적용하는 마이그레이션.
-- 신규 환경은 src/main/resources/schema.sql 에 같은 인덱스가 포함되어 있다.
--
-- 목적: 기사 목록 조회 시 기사별 댓글 수 집계 쿼리
--   SELECT c.article_id, count(c.id) FROM comments c
--   WHERE c.article_id IN (:ids) AND c.deleted = false GROUP BY c.article_id
-- 가 comments 전체를 Seq Scan 하던 것을 Index Scan 으로 바꾼다.
-- 근거와 측정: docs/cache-experiment.md 10장, perf/results/explain-comments-index.txt
--
-- 실행 방법: psql -v ON_ERROR_STOP=1 -f <이 파일>   (psql -1 / --single-transaction 금지)
--
-- CONCURRENTLY 를 쓰는 이유: 일반 CREATE INDEX 는 생성이 끝날 때까지 comments 의 INSERT/UPDATE/DELETE 를 막는다.
-- 주의:
--   1) 트랜잭션 블록 안에서 실행할 수 없다. 마이그레이션 도구를 도입하면 이 파일은 비트랜잭션으로 실행해야 한다.
--   2) 시작 시점에 열려 있던 트랜잭션이 모두 끝나야 완료된다. 오래 열린 트랜잭션(idle in transaction)이 있으면 대기한다.
--   3) 도중에 실패하면 INVALID 인덱스가 남는다. 읽기에는 쓰이지 않으면서 쓰기 때마다 갱신 비용만 든다.
--      이 상태에서 IF NOT EXISTS 로 재실행하면 "already exists, skipping" 으로 성공(exit 0)처럼 끝나므로
--      아래 검증 블록으로 실패시킨다. 복구: DROP INDEX CONCURRENTLY idx_comments_article_id; 후 재실행.
--   4) 테이블을 두 번 스캔하므로 일반 생성보다 오래 걸리고 CPU/IO 를 쓴다. 매시 정각·10분 배치 시간은 피한다.
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_comments_article_id ON comments (article_id);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_index
                   WHERE indexrelid = 'idx_comments_article_id'::regclass AND indisvalid) THEN
        RAISE EXCEPTION 'idx_comments_article_id is INVALID: DROP INDEX CONCURRENTLY idx_comments_article_id; 후 다시 실행';
    END IF;
END $$;

ANALYZE comments;
