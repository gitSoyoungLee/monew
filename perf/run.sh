#!/usr/bin/env bash
# 알림 대량 생성 상황에서 "알림 전달 지연"을 측정한다.
#
#   perf/run.sh <label> <mode: poll|sse> [users] [subs] [articles] [clients]
#
# 1) DB 초기화(schema.sql + tsvector_gin.sql) 2) 시드 3) 앱 기동(운영과 같은 -Xmx768m, Hikari 20)
# 4) 가상 클라이언트 접속 5) 기사 배치(run-rss-v2) 실행 6) 수신 지연 분석 → perf/results/<label>/
#
# 필요: 로컬 PostgreSQL(5432, postgres/pw, pg_stat_statements), monew/build/libs/*.jar, node 18+
set -euo pipefail

LABEL=${1:?label}
MODE=${2:?mode poll|sse}
USERS=${3:-50000}
SUBS=${4:-5}
ARTICLES=${5:-1000}
CLIENTS=${6:-1000}
INTERESTS=20

ROOT=$(cd "$(dirname "$0")/.." && pwd)
OUT="$ROOT/perf/results/$LABEL"
JAR=${JAR:-$(ls "$ROOT"/monew/build/libs/monew-*.jar | grep -v plain | head -1)}
export PGHOST=localhost PGPORT=5432 PGUSER=postgres PGPASSWORD=pw PGDATABASE=monew
PSQL="psql -q -v ON_ERROR_STOP=1"
mkdir -p "$OUT"

echo "== [1/6] DB 초기화"
$PSQL -c "DROP SCHEMA public CASCADE; CREATE SCHEMA public;" -c "CREATE EXTENSION IF NOT EXISTS pg_stat_statements;"
$PSQL -f "$ROOT/monew/src/main/resources/schema.sql" >/dev/null
$PSQL -f "$ROOT/monew/src/main/resources/tsvector_gin.sql" >/dev/null
$PSQL -f "$ROOT/perf/sql/batch-schema-postgresql.sql" >/dev/null   # Spring Batch 메타 테이블 (spring-batch-core 동봉 스크립트)

echo "== [2/6] 시드: users=$USERS subs=$SUBS interests=$INTERESTS articles=$ARTICLES"
$PSQL -v users="$USERS" -v interests="$INTERESTS" -v subs="$SUBS" -v articles="$ARTICLES" \
  -f "$ROOT/perf/sql/seed.sql" >/dev/null
$PSQL -At -c "SELECT id FROM users WHERE email LIKE '%@perf.test' ORDER BY (substring(nickname from 5))::int LIMIT $CLIENTS" \
  > "$OUT/users.txt"

echo "== [3/6] 앱 기동 ($JAR)"
NAVER_CLIENT_ID=x NAVER_CLIENT_SECRET=x AWS_ACCESS_KEY=x AWS_SECRET_KEY=x AWS_S3_BUCKET_NAME=x \
java -Xmx768m -Xms512m -XX:+UseG1GC -jar "$JAR" \
  --spring.profiles.active=dev \
  --spring.datasource.url=jdbc:postgresql://localhost:5432/monew \
  --spring.datasource.username=postgres --spring.datasource.password=pw \
  --spring.datasource.hikari.maximum-pool-size=20 \
  --spring.sql.init.mode=never \
  --spring.jpa.show-sql=false \
  --logging.level.root=info --logging.level.org.hibernate.SQL=warn --logging.level.org.hibernate.orm.jdbc.bind=warn \
  --logging.level.org.mongodb.driver.protocol.command=warn \
  --logging.file.path="$OUT/logs" \
  --spring.boot.admin.client.enabled=false \
  --management.health.mongo.enabled=false \
  > "$OUT/app.log" 2>&1 &
APP_PID=$!
trap 'kill $APP_PID 2>/dev/null || true' EXIT
for i in $(seq 1 120); do
  curl -sf localhost:8080/actuator/health >/dev/null 2>&1 && break
  kill -0 $APP_PID 2>/dev/null || { echo "앱 기동 실패"; tail -50 "$OUT/app.log"; exit 1; }
  sleep 1
done
$PSQL -c "SELECT pg_stat_statements_reset();" >/dev/null

CHUNKS=$(( (ARTICLES + 999) / 1000 ))
EXPECTED=$(( CLIENTS * SUBS * CHUNKS ))
echo "== [4/6] 가상 클라이언트 $CLIENTS 명 접속 (mode=$MODE, 예상 수신 $EXPECTED 건)"
node "$ROOT/perf/clients/latency-clients.mjs" --mode="$MODE" --users="$OUT/users.txt" \
  --expected="$EXPECTED" --timeout="${TIMEOUT:-900}" --out="$OUT/received.csv" > "$OUT/clients.log" 2>&1 &
CLIENT_PID=$!
sleep 15

echo "== [5/6] 기사 배치 실행 (POST /api/batch/run-rss-v2)"
T0=$(date +%s.%N)
curl -s -o /dev/null -w "batch http=%{http_code} %{time_total}s\n" -X POST localhost:8080/api/batch/run-rss-v2 | tee "$OUT/batch.txt"
T1=$(date +%s.%N)
echo "batch_wall_seconds=$(echo "$T1 - $T0" | bc)" | tee -a "$OUT/batch.txt"
for m in hikaricp.connections.pending hikaricp.connections.active jvm.memory.used; do
  curl -s "localhost:8080/actuator/metrics/$m" >> "$OUT/metrics-after-batch.json" || true; echo >> "$OUT/metrics-after-batch.json"
done

wait $CLIENT_PID || true
tail -2 "$OUT/clients.log"

echo "== [6/6] 분석"
$PSQL -c "DROP TABLE IF EXISTS perf_received; CREATE TABLE perf_received (notification_id uuid, user_id uuid, received_at_ms bigint);"
$PSQL -c "\copy perf_received FROM '$OUT/received.csv' WITH (FORMAT csv, HEADER true)"
psql -f "$ROOT/perf/sql/analyze.sql" | tee "$OUT/summary.txt"
psql -c "SELECT calls, round(total_exec_time) AS total_ms, left(regexp_replace(query, '\s+', ' ', 'g'), 90) AS query
         FROM pg_stat_statements WHERE query ILIKE '%notifications%' ORDER BY calls DESC LIMIT 8;" | tee -a "$OUT/summary.txt"
grep -iE "OutOfMemory|Exception" "$OUT/app.log" | head -5 || true
