#!/usr/bin/env python3
"""
기사 목록 API 캐시 측정 스크립트 (표준 라이브러리만 사용).

전제: docker compose up -d (monew-postgres, monew-redis), ./gradlew bootJar
사용: python3 perf/measure.py --sizes 10000 100000 --out perf/results

측정 값 (요청 1건마다 기록):
  - client_ms   : 클라이언트(같은 호스트)에서 측정한 HTTP 왕복 시간
  - elapsed_ms  : AOP(QueryStatisticsAop) 기준 컨트롤러 실행 시간
  - query_count : AOP 기준 JDBC 쿼리 실행 횟수 (Redis 명령은 포함되지 않음)
  - query_ms    : AOP 기준 쿼리 실행 시간 합
  - cache       : ArticleListCache 로그의 HIT / MISS / BYPASS (캐시 미적용이면 '-')
시나리오마다: 워밍업(첫 라운드 200회, 이후 20회) -> 측정 10회, 이를 3라운드 반복한다.
"""
import argparse
import http.client
import json
import os
import re
import socket
import statistics
import subprocess
import threading
import time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
JAR = os.path.join(ROOT, "build", "libs", "monew-v2.4.0.jar")
PORT = 8080
JAVA = os.environ.get("MEASURE_JAVA", "/usr/lib/jvm/java-17-openjdk-amd64/bin/java")
WARMUP = 20          # 라운드 사이 워밍업
WARMUP_FIRST = 200   # 시나리오 첫 라운드 워밍업 (JIT 안정화: 20회로는 라운드마다 평균이 계속 내려갔다)
MEASURE = 10
ROUNDS = 3

STAT_RE = re.compile(r"Query Statistics: URL = GET /api/articles,\s+Query Count = (\d+), "
                     r"Query Time = ([\d.]+)\(ms\), Elapsed = ([\d.]+)\(ms\)")
CACHE_RE = re.compile(r"ArticleListCache: result=(\w+), version=(-?\d+), limit=(\d+), "
                      r"cacheLayerTime=([\d.]+)\(ms\)")
INVALIDATE_RE = re.compile(r"ArticleListCache: invalidated")


def sh(cmd, inp=None):
    return subprocess.run(cmd, input=inp, capture_output=True, text=True, check=True).stdout


def psql(sql, *vars_):
    cmd = ["docker", "exec", "-i", "monew-postgres", "psql", "-U", "monew", "-d", "monew",
           "-q", "-At", "-v", "ON_ERROR_STOP=1"]
    for v in vars_:
        cmd += ["-v", v]
    return sh(cmd, sql)


def redis_cli(*args):
    return sh(["docker", "exec", "monew-redis", "redis-cli", *args]).strip()


class App:
    def __init__(self, cache_type, log_path, extra=()):
        self.cache_type = cache_type
        self.log_path = log_path
        self.extra = list(extra)
        self.proc = None
        self.offset = 0

    def start(self):
        args = [JAVA, "-Xms512m", "-Xmx512m", "-jar", JAR,
                "--spring.profiles.active=dev",
                "--spring.sql.init.mode=never",          # dev 의 schema.sql(DROP TABLE) 재실행 방지
                "--spring.jpa.show-sql=false",
                "--logging.level.org.hibernate.SQL=warn",  # SQL 로그 I/O 가 측정을 왜곡하지 않도록
                "--logging.level.org.hibernate.orm.jdbc.bind=warn",
                "--logging.level.org.mongodb.driver=error",
                "--logging.file.path=" + os.path.dirname(self.log_path) + "/applog",
                "--spring.boot.admin.client.enabled=false",
                "--monew.scheduling.enabled=false",      # 정각/10분 배치 등 스케줄러 간섭 제거
                "--monew.cache.article-list.type=" + self.cache_type,
                "--news.naver.client-id=x", "--news.naver.client-secret=x",
                "--aws.credentials.accessKey=x", "--aws.credentials.secretKey=x",
                "--aws.s3.bucket-name=x",
                "--server.port=%d" % PORT] + self.extra
        self.logf = open(self.log_path, "w")
        self.proc = subprocess.Popen(args, stdout=self.logf, stderr=subprocess.STDOUT)
        deadline = time.time() + 180
        while time.time() < deadline:
            with open(self.log_path) as f:
                content = f.read()
            if "Started MonewApplication" in content:
                self.offset = len(content.encode())
                return
            if self.proc.poll() is not None:
                raise RuntimeError("app exited:\n" + content[-3000:])
            time.sleep(1)
        raise RuntimeError("app start timeout")

    def stop(self):
        if self.proc:
            self.proc.terminate()
            self.proc.wait(30)
            self.logf.close()

    def new_lines(self):
        with open(self.log_path, "rb") as f:
            f.seek(self.offset)
            data = f.read()
        # 마지막 줄이 아직 쓰이는 중일 수 있으므로 완성된 줄만 소비
        cut = data.rfind(b"\n") + 1
        self.offset += cut
        return data[:cut].decode(errors="replace").splitlines()


class Client:
    def __init__(self, user_id):
        self.user_id = user_id
        self.conn = http.client.HTTPConnection("localhost", PORT, timeout=60)

    def get_list(self):
        t0 = time.perf_counter_ns()
        self.conn.request("GET", "/api/articles?orderBy=publishDate&direction=DESC&limit=50",
                          headers={"Monew-Request-User-Id": self.user_id})
        resp = self.conn.getresponse()
        body = resp.read()
        t1 = time.perf_counter_ns()
        if resp.status != 200:
            raise RuntimeError("status %d %s" % (resp.status, body[:300]))
        return (t1 - t0) / 1e6, json.loads(body)


def one_request(app, client, before=None):
    if before:
        before()
    client_ms, body = client.get_list()
    stat, cache, invalidated = None, "-", False
    deadline = time.time() + 5
    while stat is None and time.time() < deadline:
        for line in app.new_lines():
            m = STAT_RE.search(line)
            if m:
                stat = m
            c = CACHE_RE.search(line)
            if c:
                cache = c.group(1)
            if INVALIDATE_RE.search(line):
                invalidated = True
        if stat is None:
            time.sleep(0.01)
    if stat is None:
        raise RuntimeError("AOP log line not found")
    return {
        "client_ms": client_ms,
        "elapsed_ms": float(stat.group(3)),
        "query_count": int(stat.group(1)),
        "query_ms": float(stat.group(2)),
        "cache": cache,
        "invalidated": invalidated,
        "size": body["size"],
        "total": body["totalElements"],
    }


def scenario(app, client, name, before=None, expect_cache=None):
    rounds = []
    for r in range(ROUNDS):
        for _ in range(WARMUP_FIRST if r == 0 else WARMUP):
            one_request(app, client, before)
        samples = [one_request(app, client, before) for _ in range(MEASURE)]
        caches = {s["cache"] for s in samples}
        if expect_cache and caches != {expect_cache}:
            raise RuntimeError("%s: unexpected cache results %s" % (name, caches))
        if any(s["invalidated"] for s in samples):
            raise RuntimeError("%s: invalidation happened during measurement" % name)
        rounds.append(samples)
        print("  %-28s round %d: client %.2fms elapsed %.2fms queries %s query_ms %.2f" % (
            name, r + 1, mean(samples, "client_ms"), mean(samples, "elapsed_ms"),
            sorted({s["query_count"] for s in samples}), mean(samples, "query_ms")), flush=True)
    return {"name": name, "rounds": rounds}


def mean(samples, key):
    return statistics.fmean(s[key] for s in samples)


class Resp:
    """측정 중 캐시 버전을 올리기 위한 최소 RESP 클라이언트 (지속 연결).
    요청마다 docker exec redis-cli 프로세스를 띄우면 그 CPU 사용이 측정 시간에 섞인다."""

    def __init__(self, host="localhost", port=6379):
        self.sock = socket.create_connection((host, port))
        self.f = self.sock.makefile("rb")

    def cmd(self, *args):
        out = "*%d\r\n" % len(args) + "".join("$%d\r\n%s\r\n" % (len(a.encode()), a) for a in args)
        self.sock.sendall(out.encode())
        return self.f.readline().decode().strip()


_resp = None


def bump_version():
    global _resp
    if _resp is None:
        _resp = Resp()
    _resp.cmd("INCR", "monew:article-list:version")


def batch_concurrency(app, client, label, rows_per_chunk=1000, chunks=50):
    """
    배치 쓰기 부하 시뮬레이션: BatchArticleWriter 와 같은 형태(청크마다 1,000건 INSERT 후 커밋)를
    별도 커넥션(psql)에서 수행하는 동안 목록 API 를 연속 호출한다.
    같은 횟수만큼 쓰기 없이 호출한 값(baseline)과 비교한다.
    """
    sql = []
    for c in range(chunks):
        start = c * rows_per_chunk
        sql.append(
            "BEGIN; INSERT INTO articles (id, title, source, source_url, summary, view_count, "
            "published_date, deleted, created_at, updated_at) "
            "SELECT gen_random_uuid(), 'batch-sim ' || i, 'NAVER', 'https://batch-sim/' || i, "
            "repeat('batch summary ', 8), 0, now() - random() * interval '30 days', false, now(), now() "
            "FROM generate_series(%d, %d) i ON CONFLICT (source_url) DO NOTHING; COMMIT;"
            % (start + 1, start + rows_per_chunk))
    script = "\n".join(sql)

    # baseline: 쓰기 없이 연속 호출
    for _ in range(WARMUP_FIRST):
        one_request(app, client)
    baseline = [one_request(app, client) for _ in range(60)]

    done = threading.Event()
    writer_time = {}

    def writer():
        t0 = time.perf_counter()
        psql(script)
        writer_time["s"] = time.perf_counter() - t0
        done.set()

    th = threading.Thread(target=writer)
    th.start()
    during = []
    while not done.is_set():
        during.append(one_request(app, client))
    th.join()

    # 정리: 시뮬레이션 데이터 삭제 후 통계 갱신, 캐시 버전 증가(배치 완료 무효화와 동일)
    # 시뮬레이션 행에는 자식 행(댓글·조회 이력)이 없다. FK ON DELETE CASCADE 트리거를 그대로 두면
    # comments.article_id 등에 인덱스가 없어 행마다 전체 스캔이 일어나 수십 분이 걸리므로 트리거를 끄고 지운다.
    psql("SET session_replication_role = replica; "
         "DELETE FROM articles WHERE source_url LIKE 'https://batch-sim/%';")
    psql("VACUUM ANALYZE articles;")
    if app.cache_type == "redis":
        bump_version()
    print("  batch-sim %-10s baseline %.2fms (n=%d) / during %.2fms (n=%d, max %.2f) writer %.1fs" % (
        label, mean(baseline, "client_ms"), len(baseline), mean(during, "client_ms"), len(during),
        max(s["client_ms"] for s in during), writer_time["s"]), flush=True)
    return {"label": label, "baseline": baseline, "during": during,
            "writer_seconds": writer_time["s"], "rows": rows_per_chunk * chunks}


ANY_STAT_RE = re.compile(r"Query Statistics: URL = (\S+ \S+),\s+Query Count = (\d+), "
                         r"Query Time = ([\d.]+)\(ms\), Elapsed = ([\d.]+)\(ms\)")
COMMENT_INDEX = "idx_comments_article_id"
WRITE_MARK = "perf-write-"


def set_comment_index(on):
    """댓글 집계 인덱스만 켜고 끈다. 기사 정렬 인덱스(idx_articles_published)는 이 실험 범위 밖이라 항상 없음."""
    psql("DROP INDEX IF EXISTS idx_articles_published; DROP INDEX IF EXISTS idx_comments_article;")
    if on:
        psql("CREATE INDEX IF NOT EXISTS %s ON comments (article_id);" % COMMENT_INDEX)
    else:
        psql("DROP INDEX IF EXISTS %s;" % COMMENT_INDEX)
    psql("VACUUM ANALYZE comments;")
    psql("VACUUM ANALYZE articles;")
    idx = psql("SELECT string_agg(indexname, ',' ORDER BY indexname) FROM pg_indexes "
               "WHERE tablename IN ('articles', 'comments');").strip()
    print("  indexes: %s" % idx, flush=True)
    return idx


def post_comment(app, conn, user_id, article_id, seq):
    body = json.dumps({"articleId": article_id, "userId": user_id,
                       "content": WRITE_MARK + str(seq)})
    t0 = time.perf_counter_ns()
    conn.request("POST", "/api/comments", body=body,
                 headers={"Monew-Request-User-Id": user_id, "Content-Type": "application/json"})
    resp = conn.getresponse()
    data = resp.read()
    t1 = time.perf_counter_ns()
    if resp.status not in (200, 201):
        raise RuntimeError("comment status %d %s" % (resp.status, data[:300]))
    stat = None
    deadline = time.time() + 5
    while stat is None and time.time() < deadline:
        for line in app.new_lines():
            m = ANY_STAT_RE.search(line)
            if m and m.group(1) == "POST /api/comments":
                stat = m
        if stat is None:
            time.sleep(0.01)
    if stat is None:
        raise RuntimeError("AOP log line for POST /api/comments not found")
    return {"client_ms": (t1 - t0) / 1e6, "elapsed_ms": float(stat.group(4)),
            "query_count": int(stat.group(2)), "query_ms": float(stat.group(3))}


def comment_write(app, user_id, article_ids, label):
    """댓글 등록 API(POST /api/comments) 쓰기 시간. 목록 측정과 같은 워밍업/라운드 구성.
    대상 기사는 고정된 목록을 순환한다(두 인덱스 상태에서 동일). 끝나면 등록한 댓글을 지운다."""
    conn = http.client.HTTPConnection("localhost", PORT, timeout=60)
    seq = 0
    rounds = []
    for r in range(ROUNDS):
        for _ in range(WARMUP_FIRST if r == 0 else WARMUP):
            post_comment(app, conn, user_id, article_ids[seq % len(article_ids)], seq)
            seq += 1
        samples = []
        for _ in range(MEASURE):
            samples.append(post_comment(app, conn, user_id, article_ids[seq % len(article_ids)], seq))
            seq += 1
        rounds.append(samples)
        print("  %-28s round %d: client %.2fms elapsed %.2fms queries %s query_ms %.2f" % (
            "comment-write " + label, r + 1, mean(samples, "client_ms"), mean(samples, "elapsed_ms"),
            sorted({s["query_count"] for s in samples}), mean(samples, "query_ms")), flush=True)
    return {"name": "comment_write_" + label, "rounds": rounds, "posted": seq}


def bulk_comment_insert(user_id, label, rows=10000, repeat=5):
    """DB 단독 쓰기 비용: 댓글 rows건을 한 트랜잭션으로 INSERT 하는 시간(서버 측 clock_timestamp 차이)."""
    times = []
    for i in range(repeat):
        out = psql(
            "BEGIN;"
            "CREATE TEMP TABLE IF NOT EXISTS t0 (v timestamptz); TRUNCATE t0;"
            # 대상 기사 목록은 시간 측정 전에 만든다 (배열 원소 접근은 행마다 배열 전체를 풀어 느려서 조인으로)
            "CREATE TEMP TABLE IF NOT EXISTS ids AS SELECT row_number() OVER (ORDER BY id) AS rn, id FROM articles;"
            "INSERT INTO t0 VALUES (clock_timestamp());"
            "INSERT INTO comments (id, user_id, article_id, content, like_count, deleted, created_at, updated_at) "
            "SELECT gen_random_uuid(), '%s', ids.id, '%s' || g, 0, false, now(), now() "
            "FROM generate_series(1, %d) g JOIN ids ON ids.rn = 1 + (g * 7919) %% 100000;"
            "SELECT extract(epoch FROM clock_timestamp() - v) * 1000 FROM t0;"
            "COMMIT;" % (user_id, WRITE_MARK + "bulk-", rows))
        ms = float(out.strip().splitlines()[-1])
        times.append(ms)
        psql("DELETE FROM comments WHERE content LIKE '%s%%';" % WRITE_MARK)
        psql("VACUUM ANALYZE comments;")
    print("  bulk-insert %-8s %d rows x%d: %s ms" % (label, rows, repeat,
                                                     ", ".join("%.1f" % t for t in times)), flush=True)
    return {"label": label, "rows": rows, "ms": times}


def run_matrix(args):
    """댓글 인덱스 실험: 한 번의 실행 안에서 {캐시 X/적중} x {인덱스 X/O} 4가지를 같은 데이터로 측정.
    순서 편향 확인을 위해 정방향(X -> O) 다음 역방향(O -> X)을 한 번 더 돈다."""
    n = args.sizes[0]
    results = {"env": env_info(), "mode": "matrix", "n": n, "passes": []}
    print("== matrix n=%d" % n, flush=True)
    print(psql(open(os.path.join(ROOT, "perf", "seed.sql")).read(), "n=%d" % n).strip(), flush=True)
    user_id = psql("SELECT id FROM users WHERE nickname = 'user1';").strip()
    write_articles = psql("SELECT id FROM articles ORDER BY md5(id::text) LIMIT 200;").split()
    fingerprint_sql = ("SELECT (SELECT count(*) FROM articles) || '/' || (SELECT count(*) FROM comments) "
                       "|| '/' || (SELECT count(*) FROM article_views);")

    for pass_name, order in (("forward", (False, True)), ("reverse", (True, False))):
        p = {"name": pass_name, "states": {}}
        for idx_on in order:
            key = "index" if idx_on else "no_index"
            print("-- pass=%s state=%s" % (pass_name, key), flush=True)
            st = {"indexes": set_comment_index(idx_on), "rows": psql(fingerprint_sql).strip()}

            app = App("none", os.path.join(args.out, "app-matrix-%s-%s-none.log" % (pass_name, key)))
            app.start()
            try:
                st["no_cache"] = scenario(app, Client(user_id), "no-cache/" + key)
                if pass_name == "forward":
                    st["comment_write"] = comment_write(app, user_id, write_articles, key)
            finally:
                app.stop()
            if pass_name == "forward":
                psql("DELETE FROM comments WHERE content LIKE '%s%%';" % WRITE_MARK)
                psql("VACUUM ANALYZE comments;")
                st["bulk_insert"] = bulk_comment_insert(user_id, key)

            redis_cli("FLUSHALL")
            app = App("redis", os.path.join(args.out, "app-matrix-%s-%s-redis.log" % (pass_name, key)))
            app.start()
            try:
                st["redis_hit"] = scenario(app, Client(user_id), "redis-hit/" + key, expect_cache="HIT")
            finally:
                app.stop()
            p["states"][key] = st
        results["passes"].append(p)

    set_comment_index(True)  # schema.sql 과 같은 최종 상태로 둔다
    path = os.path.join(args.out, "results-comment-index.json")
    with open(path, "w") as f:
        json.dump(results, f, ensure_ascii=False, indent=1)
    print("saved", path)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--sizes", nargs="+", type=int, default=[10000, 100000])
    ap.add_argument("--out", default=os.path.join(ROOT, "perf", "results"))
    ap.add_argument("--matrix", action="store_true",
                    help="댓글 인덱스 실험: 한 실행 안에서 캐시 X/적중 x 인덱스 X/O (--sizes 첫 값만 사용)")
    ap.add_argument("--with-index", action="store_true",
                    help="보조 실험: 정렬/댓글 인덱스를 추가한 상태에서 측정")
    args = ap.parse_args()
    os.makedirs(args.out, exist_ok=True)

    # 스키마 생성 (dev 프로필 schema.sql 과 동일)
    with open(os.path.join(ROOT, "src", "main", "resources", "schema.sql")) as f:
        psql(f.read())
    # Spring Batch 메타 테이블 (BatchMetrics 가 기동 시 조회). 이미 있으면 건너뛴다.
    if psql("SELECT to_regclass('batch_job_instance') IS NULL;").strip() == "t":
        with open(os.path.join(ROOT, "src", "test", "resources", "schema-batch-postgres.sql")) as f:
            psql(f.read())

    if args.matrix:
        run_matrix(args)
        return

    results = {"env": env_info(), "sizes": {}}
    seed = open(os.path.join(ROOT, "perf", "seed.sql")).read()
    for n in args.sizes:
        print("== n=%d" % n, flush=True)
        print(psql(seed, "n=%d" % n).strip(), flush=True)
        user_id = psql("SELECT id FROM users WHERE nickname = 'user1';").strip()
        res = {}

        if args.with_index:
            psql("CREATE INDEX IF NOT EXISTS idx_articles_published "
                 "ON articles (published_date DESC, created_at DESC) WHERE deleted = false; "
                 "CREATE INDEX IF NOT EXISTS idx_comments_article ON comments (article_id); "
                 "ANALYZE;")
        else:
            psql("DROP INDEX IF EXISTS idx_articles_published; "
                 "DROP INDEX IF EXISTS idx_comments_article; "
                 "DROP INDEX IF EXISTS idx_comments_article_id; ANALYZE;")

        # 1) 캐시 미적용
        app = App("none", os.path.join(args.out, "app-none-%d.log" % n))
        app.start()
        try:
            c = Client(user_id)
            res["no_cache"] = scenario(app, c, "no-cache")
            res["batch_no_cache"] = batch_concurrency(app, c, "no-cache")
        finally:
            app.stop()

        # 2) Redis: 미스 / 적중
        redis_cli("FLUSHALL")
        app = App("redis", os.path.join(args.out, "app-redis-%d.log" % n))
        app.start()
        try:
            c = Client(user_id)
            res["redis_miss"] = scenario(app, c, "redis-miss", before=bump_version,
                                         expect_cache="MISS")
            res["redis_hit"] = scenario(app, c, "redis-hit", expect_cache="HIT")
            res["batch_redis"] = batch_concurrency(app, c, "redis-hit")
        finally:
            app.stop()

        # 3) Caffeine 적중 (비교용)
        app = App("caffeine", os.path.join(args.out, "app-caffeine-%d.log" % n))
        app.start()
        try:
            c = Client(user_id)
            res["caffeine_hit"] = scenario(app, c, "caffeine-hit", expect_cache="HIT")
        finally:
            app.stop()

        results["sizes"][str(n)] = res

    name = "results-index.json" if args.with_index else "results.json"
    with open(os.path.join(args.out, name), "w") as f:
        json.dump(results, f, ensure_ascii=False, indent=1)
    print("saved", os.path.join(args.out, name))


def env_info():
    def run(cmd):
        try:
            return subprocess.run(cmd, capture_output=True, text=True, shell=True).stdout.strip()
        except Exception as e:  # noqa
            return str(e)

    return {
        "cpu": run("grep -m1 'model name' /proc/cpuinfo | cut -d: -f2"),
        "nproc": run("nproc"),
        "mem": run("free -g | awk '/Mem/{print $2\"GiB\"}'"),
        "java": run(JAVA + " -version 2>&1 | grep -m1 version"),
        "postgres": psql("SHOW server_version;").strip(),
        "redis": redis_cli("INFO", "server").split("redis_version:")[1].split()[0],
    }


if __name__ == "__main__":
    main()
