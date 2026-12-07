-- 알림 전달 지연 분석
-- 사용법: run.sh 가 perf_received 테이블에 수신 CSV 를 적재한 뒤 실행
--
-- 지연(latency) = 클라이언트 수신 시각 - 원인 시각
-- 원인 시각 = 해당 알림의 관심사(resource_id)에 연결된 기사 중,
--            알림 생성 시각 이전에 저장된 가장 최근 기사의 created_at
--            (= 그 알림을 만든 청크에서 기사가 저장된 시각)

DROP TABLE IF EXISTS perf_latency;
CREATE TABLE perf_latency AS
SELECT r.notification_id,
       r.user_id,
       to_timestamp(r.received_at_ms / 1000.0) AS received_at,
       n.created_at                            AS notification_created_at,
       o.origin_at,
       (r.received_at_ms / 1000.0 - extract(epoch FROM o.origin_at)) * 1000 AS latency_ms
FROM perf_received r
JOIN notifications n ON n.id = r.notification_id
CROSS JOIN LATERAL (
    SELECT max(a.created_at) AS origin_at
    FROM article_interests ai
    JOIN articles a ON a.id = ai.article_id
    WHERE ai.interest_id = n.resource_id
      AND a.created_at <= n.created_at
) o;

\echo '=== 알림 전달 지연 (ms): 원인(기사 저장) → 클라이언트 수신 ==='
SELECT count(*)                                                        AS samples,
       round(avg(latency_ms))                                          AS avg_ms,
       round(percentile_cont(0.50) WITHIN GROUP (ORDER BY latency_ms)) AS p50_ms,
       round(percentile_cont(0.95) WITHIN GROUP (ORDER BY latency_ms)) AS p95_ms,
       round(percentile_cont(0.99) WITHIN GROUP (ORDER BY latency_ms)) AS p99_ms,
       round(max(latency_ms))                                          AS max_ms
FROM perf_latency;

\echo '=== 참고: 원인 → 알림 row 생성 (ms) ==='
SELECT round(percentile_cont(0.50) WITHIN GROUP (ORDER BY ms)) AS p50_ms,
       round(percentile_cont(0.95) WITHIN GROUP (ORDER BY ms)) AS p95_ms,
       round(max(ms))                                          AS max_ms
FROM (SELECT extract(epoch FROM (notification_created_at - origin_at)) * 1000 AS ms FROM perf_latency) t;

\echo '=== 전체 알림 수 / (사용자, 관심사) 중복 ==='
SELECT (SELECT count(*) FROM notifications) AS total_notifications,
       (SELECT count(*) FROM (SELECT 1 FROM notifications GROUP BY user_id, resource_id HAVING count(*) > 1) d)
           AS duplicated_user_interest_pairs;

\echo '=== 배치 Job 소요 시간 ==='
SELECT job_execution_id, status,
       round(extract(epoch FROM (end_time - start_time))::numeric, 2) AS seconds
FROM batch_job_execution ORDER BY job_execution_id DESC LIMIT 3;
