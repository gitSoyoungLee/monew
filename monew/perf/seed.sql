-- 성능 측정용 데이터 생성 (psql -v n=10000 -f seed.sql)
-- 분포: 사용자 1,000명 / 기사 n건 (게시일·생성일 최근 30일 균등 랜덤, 출처 4종 순환)
--       댓글 3n건 (기사·작성자 균등 랜덤) / 조회 이력 약 2n건 (사용자·기사 균등 랜덤, 중복 제거)
--       측정 사용자(user1)는 최신 기사 50건 중 10건을 조회한 상태
\set ON_ERROR_STOP on
TRUNCATE comment_likes, comments, notifications, article_views, article_interests,
    subscriptions, interest_keywords, articles, users, interests, keywords CASCADE;

SELECT setseed(0.42);

INSERT INTO users (id, email, nickname, password, deleted, created_at, updated_at)
SELECT gen_random_uuid(), 'user' || i || '@test.com', 'user' || i, 'pw', false, now(), now()
FROM generate_series(1, 1000) i;

INSERT INTO articles (id, title, source, source_url, summary, view_count, published_date, deleted,
                      created_at, updated_at)
SELECT gen_random_uuid(),
       '측정용 기사 제목 ' || i || ' ' || md5(i::text),
       (ARRAY ['NAVER','CHOSUN','HANKYUNG','YONHAP'])[1 + (i % 4)],
       'https://news.example/' || i,
       repeat('요약 문장 ' || md5((i * 7)::text) || ' ', 4),
       floor(random() * 1000)::bigint,
       now() - random() * interval '30 days',
       false,
       now() - random() * interval '30 days',
       now()
FROM generate_series(1, :n) i;

CREATE TEMP TABLE a_rn AS SELECT id, row_number() OVER (ORDER BY id) rn FROM articles;
CREATE TEMP TABLE u_rn AS SELECT id, row_number() OVER (ORDER BY id) rn FROM users;
CREATE INDEX ON a_rn (rn);
CREATE INDEX ON u_rn (rn);

INSERT INTO comments (id, user_id, article_id, content, like_count, deleted, created_at, updated_at)
SELECT gen_random_uuid(), u.id, a.id, '측정용 댓글 ' || r.g, 0, false, now(), now()
FROM (SELECT g, 1 + floor(random() * :n)::int ar, 1 + floor(random() * 1000)::int ur
      FROM generate_series(1, 3 * :n) g) r
         JOIN a_rn a ON a.rn = r.ar
         JOIN u_rn u ON u.rn = r.ur;

INSERT INTO article_views (id, user_id, article_id, viewed_at, created_at, updated_at)
SELECT gen_random_uuid(), u.id, a.id, now(), now(), now()
FROM (SELECT g, 1 + floor(random() * :n)::int ar, 1 + floor(random() * 1000)::int ur
      FROM generate_series(1, 2 * :n) g) r
         JOIN a_rn a ON a.rn = r.ar
         JOIN u_rn u ON u.rn = r.ur
ON CONFLICT (user_id, article_id) DO NOTHING;

-- 측정 사용자: 최신 50건 중 10건 조회
INSERT INTO article_views (id, user_id, article_id, viewed_at, created_at, updated_at)
SELECT gen_random_uuid(), (SELECT id FROM users WHERE nickname = 'user1'), t.id, now(), now(), now()
FROM (SELECT id FROM articles WHERE deleted = false
      ORDER BY published_date DESC, created_at DESC LIMIT 50) t
ORDER BY random()
LIMIT 10
ON CONFLICT (user_id, article_id) DO NOTHING;

VACUUM ANALYZE;

SELECT (SELECT count(*) FROM articles) articles, (SELECT count(*) FROM comments) comments,
       (SELECT count(*) FROM article_views) views, (SELECT count(*) FROM users) users;
