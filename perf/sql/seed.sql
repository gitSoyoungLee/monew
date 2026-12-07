-- 알림 대량 생성 시나리오용 시드 데이터
-- 사용법: psql -v users=50000 -v interests=20 -v subs=5 -v articles=1000 -f seed.sql
--  * 사용자 :users 명, 관심사 :interests 개 (관심사 i 의 키워드 = 'perfkw{i}')
--  * 사용자마다 관심사 :subs 개 구독 (u 번 사용자는 (u+j) mod K 번 관심사, j=0..subs-1 → 관심사별 구독자 수 균등)
--  * dummy_articles :articles 건, 기사 a 는 제목에 'perfkw{a mod K}' 포함 → 모든 관심사가 새 기사를 받음
--  → 기사 배치 1회(청크 1개) 당 예상 알림 수 = users * subs

INSERT INTO interests (id, name, subscriber_count, created_at)
SELECT gen_random_uuid(), 'perf-interest-' || i, 0, now()
FROM generate_series(0, :interests - 1) i;

INSERT INTO keywords (id, name, created_at)
SELECT gen_random_uuid(), 'perfkw' || i, now()
FROM generate_series(0, :interests - 1) i;

INSERT INTO interest_keywords (id, interest_id, keyword_id, created_at)
SELECT gen_random_uuid(), it.id, k.id, now()
FROM interests it
JOIN keywords k ON k.name = 'perfkw' || substring(it.name from 'perf-interest-(\d+)');

INSERT INTO users (id, email, nickname, password, created_at)
SELECT gen_random_uuid(), 'perf' || u || '@perf.test', 'perf' || u, 'perf1234!', now()
FROM generate_series(0, :users - 1) u;

INSERT INTO subscriptions (id, user_id, interest_id, created_at)
SELECT gen_random_uuid(), us.id, it.id, now()
FROM (SELECT id, (substring(nickname from 5))::int AS n FROM users WHERE email LIKE '%@perf.test') us
CROSS JOIN generate_series(0, :subs - 1) j
JOIN interests it ON it.name = 'perf-interest-' || ((us.n + j) % :interests);

UPDATE interests it
SET subscriber_count = (SELECT count(*) FROM subscriptions s WHERE s.interest_id = it.id);

INSERT INTO dummy_articles (id, title, source, source_url, summary, view_count, published_date, deleted)
SELECT gen_random_uuid(),
       'perf article ' || a || ' perfkw' || (a % :interests),
       'perf',
       'https://perf.test/' || md5(random()::text || a),
       'summary ' || a,
       0, now(), false
FROM generate_series(0, :articles - 1) a;

ANALYZE;
