-- refactor/notification-sse 운영 DB 반영 스크립트 (운영은 spring.sql.init.mode=never 이므로 수동 실행)
-- CONCURRENTLY: 운영 중 테이블 잠금 없이 인덱스 생성 (트랜잭션 블록 밖에서 실행)
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_notifications_user_unconfirmed
    ON notifications (user_id, created_at, id) WHERE confirmed = false;
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_notifications_confirmed_updated
    ON notifications (updated_at) WHERE confirmed = true;
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_subscriptions_interest
    ON subscriptions (interest_id);

-- 기존에 '모두 확인'으로 확인된 알림은 updated_at 이 비어 있을 수 있다 → 삭제 배치 기준(updated_at) 보정
UPDATE notifications SET updated_at = created_at WHERE confirmed = true AND updated_at IS NULL;
