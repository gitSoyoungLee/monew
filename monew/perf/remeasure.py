#!/usr/bin/env python3
"""
기사 목록 API 단계별 재측정 (측정 전용 브랜치 perf/remeasure-stages).

단계 (코드는 같은 jar, monew.bench.list-mode / monew.cache.article-list.type 프로퍼티로만 전환)
  1 N+1 원본           : list-mode=n-plus-one, cache=none, 댓글 인덱스 없음
  2 IN 절 일괄 조회      : list-mode=in,         cache=none, 댓글 인덱스 없음
  3 2 + Redis 캐시      : cache=redis (적중/미적중 분리), 댓글 인덱스 없음
  4 3 + 댓글 인덱스      : cache=redis (적중/미적중 분리), comments(article_id) 인덱스

각 단계: 콜드 1회 -> 워밍업 5회 -> 측정 10회 (평균/최소/최대)
  콜드 = 앱 중지 -> PostgreSQL 컨테이너 재시작(shared_buffers 비움) -> OS 페이지 캐시 비움(drop_caches)
         -> Redis FLUSHALL -> 앱 기동 -> 첫 요청. (앱 JVM 도 갓 기동한 상태이므로 JIT/클래스 로딩 비용 포함)
버퍼 읽기: MySQL Innodb_buffer_pool_reads 대신 PostgreSQL pg_statio_user_tables 의
  heap_blks_read + idx_blks_read (shared_buffers 에 없어 OS 에서 읽은 블록 수, 8KB 단위)를 구간 전후 차이로 기록.
  OS 페이지 캐시에서 온 읽기도 read 로 세므로 "디스크 읽기"의 상한이다.

사용: python3 perf/remeasure.py   (기본: base 1~4단계 -> prev 1~2단계를 한 실행에서)
  base = public 스키마, perf/seed.sql (기사 10만 / 댓글 30만)
  prev = bench 스키마, performance-test-N+1 브랜치의 bench/seed.sql (733ms 측정과 같은 시드, 기사 10만 / 댓글 100만)
"""
import argparse
import json
import os
import statistics
import subprocess
import time

import measure as m

IDX = "idx_comments_article_id"
WARMUP = 5
RUNS = 10


def stats_snapshot(schema):
    """앱 백엔드의 통계는 유휴 상태에서 최대 10초 뒤 반영되므로 11초 기다린 뒤 읽는다."""
    time.sleep(11)
    out = m.psql("SELECT coalesce(sum(heap_blks_read),0) + coalesce(sum(idx_blks_read),0), "
                 "coalesce(sum(heap_blks_hit),0) + coalesce(sum(idx_blks_hit),0) "
                 "FROM pg_statio_user_tables WHERE schemaname = '%s' "
                 "AND relname IN ('articles','comments','article_views','users');" % schema)
    r, h = out.strip().split("|")
    return int(r), int(h)


def delta(a, b):
    return {"blks_read": b[0] - a[0], "blks_hit": b[1] - a[1]}


def summary(samples):
    out = {"n": len(samples)}
    for k in ("client_ms", "elapsed_ms", "query_ms"):
        xs = [s[k] for s in samples]
        out[k] = {"avg": statistics.fmean(xs), "min": min(xs), "max": max(xs)}
    out["query_count"] = sorted({s["query_count"] for s in samples})
    out["cache"] = sorted({s["cache"] for s in samples})
    return out


def indexes(schema):
    return m.psql("SELECT string_agg(indexname, ',' ORDER BY indexname) FROM pg_indexes "
                  "WHERE schemaname = '%s' AND tablename = 'comments';" % schema).strip()


def set_index(schema, on):
    if on:
        m.psql("CREATE INDEX IF NOT EXISTS %s ON %s.comments (article_id);" % (IDX, schema))
    else:
        m.psql("DROP INDEX IF EXISTS %s.%s;" % (schema, IDX))
    m.psql("VACUUM ANALYZE %s.comments;" % schema)


def cold_reset():
    subprocess.run(["docker", "restart", "monew-postgres"], check=True, capture_output=True)
    for _ in range(60):
        if subprocess.run(["docker", "exec", "monew-postgres", "pg_isready", "-U", "monew",
                           "-d", "monew"], capture_output=True).returncode == 0:
            break
        time.sleep(1)
    subprocess.run("sync; echo 3 > /proc/sys/vm/drop_caches", shell=True, check=True)
    m.redis_cli("FLUSHALL")


def explain(schema, out_path, label):
    ids = m.psql("SET search_path TO %s; SELECT string_agg(quote_literal(id), ',') FROM "
                 "(SELECT id FROM articles WHERE deleted = false "
                 "ORDER BY published_date DESC, created_at DESC LIMIT 50) t;" % schema).strip()
    q = ("SELECT c.article_id, count(c.id) FROM comments c WHERE c.article_id IN (%s) "
         "AND c.deleted = false GROUP BY c.article_id" % ids)
    plan = ""
    for _ in range(3):  # 마지막(웜) 결과를 남긴다
        plan = m.psql("SET search_path TO %s; EXPLAIN (ANALYZE, BUFFERS) %s;" % (schema, q))
    with open(out_path, "a") as f:
        f.write("===== %s (schema=%s, indexes=%s)\n%s\n" % (label, schema, indexes(schema), plan))
    return [l for l in plan.splitlines() if "Scan" in l or "Execution Time" in l]


def run_stage(args, stage, user_id):
    schema = args.schema
    mode = "n-plus-one" if stage == 1 else "in"
    cache = "redis" if stage in (3, 4) else "none"
    set_index(schema, stage == 4)
    res = {"stage": stage, "list_mode": mode, "cache": cache, "comment_indexes": indexes(schema)}
    print("== stage %d mode=%s cache=%s indexes=%s" % (stage, mode, cache, res["comment_indexes"]),
          flush=True)

    extra = ["--monew.bench.list-mode=" + mode]
    if schema != "public":
        extra.append("--spring.datasource.url=jdbc:postgresql://localhost:5432/monew"
                     "?currentSchema=%s,public" % schema)
    cold_reset()
    app = m.App(cache, os.path.join(args.out, "app-remeasure-%s-%d.log" % (args.dataset, stage)),
                extra)
    app.start()
    try:
        c = m.Client(user_id)
        s0 = stats_snapshot(schema)
        cold = m.one_request(app, c)
        s1 = stats_snapshot(schema)
        res["cold"] = dict(cold, **delta(s0, s1))
        print("  cold: client %.2f query %.2f count %d blks_read %d" % (
            cold["client_ms"], cold["query_ms"], cold["query_count"], res["cold"]["blks_read"]),
            flush=True)

        phases = [("hit" if cache == "redis" else "warm", None, "HIT" if cache == "redis" else None)]
        if cache == "redis":
            phases.append(("miss", m.bump_version, "MISS"))
        for name, before, expect in phases:
            for _ in range(WARMUP):
                m.one_request(app, c, before)
            a = stats_snapshot(schema)
            samples = [m.one_request(app, c, before) for _ in range(RUNS)]
            b = stats_snapshot(schema)
            if expect and {s["cache"] for s in samples} != {expect}:
                raise RuntimeError("stage %d %s: unexpected cache %s" % (
                    stage, name, {s["cache"] for s in samples}))
            sm = summary(samples)
            sm.update(delta(a, b))
            res[name] = {"summary": sm, "samples": samples}
            print("  %-4s: client avg %.2f (min %.2f, max %.2f) query %.2f count %s blks_read %d"
                  % (name, sm["client_ms"]["avg"], sm["client_ms"]["min"], sm["client_ms"]["max"],
                     sm["query_ms"]["avg"], sm["query_count"], sm["blks_read"]), flush=True)
    finally:
        app.stop()
    if stage in (2, 4):
        res["explain"] = explain(schema, args.explain_out, "stage %d" % stage)
    return res


def prepare(args, dataset):
    args.dataset = dataset
    args.schema = "public" if dataset == "base" else "bench"
    sch = args.schema
    counts = m.psql("SELECT (SELECT count(*) FROM %s.articles) || '/' || (SELECT count(*) FROM "
                    "%s.comments) || '/' || (SELECT count(*) FROM %s.article_views) || '/' || "
                    "(SELECT count(*) FROM %s.users);" % (sch, sch, sch, sch)).strip()
    if dataset == "base":
        user_id = m.psql("SELECT id FROM public.users WHERE nickname = 'user1';").strip()
    else:  # 733ms 측정과 같은 측정 사용자 (bench/seed.sql)
        user_id = "00000000-0000-0000-0000-000000000001"
    info = {"dataset": dataset, "schema": sch,
            "counts(articles/comments/views/users)": counts, "user_id": user_id,
            "sizes": m.psql("SELECT string_agg(relname || '=' || pg_size_pretty("
                            "pg_total_relation_size(relid)), ', ' ORDER BY relname) FROM "
                            "pg_statio_user_tables WHERE schemaname = '%s' AND relname IN "
                            "('articles','comments','article_views','users');" % sch).strip(),
            "stages": []}
    print("dataset=%s counts=%s sizes=%s" % (dataset, counts, info["sizes"]), flush=True)
    return info, user_id


def main():
    """한 번의 실행 안에서: base(현재 10만/30만) 1~4단계 -> prev(733ms 측정 시드, 10만/100만) 1~2단계."""
    ap = argparse.ArgumentParser()
    ap.add_argument("--plan", nargs="+", default=["base:1,2,3,4", "prev:1,2"])
    ap.add_argument("--out", default=os.path.join(m.ROOT, "perf", "results"))
    args = ap.parse_args()
    args.explain_out = os.path.join(args.out, "explain-remeasure.txt")
    if os.path.exists(args.explain_out):
        os.remove(args.explain_out)
    results = {"env": m.env_info(), "shared_buffers": m.psql("SHOW shared_buffers;").strip(),
               "warmup": WARMUP, "runs": RUNS, "datasets": []}
    path = os.path.join(args.out, "results-remeasure.json")
    for item in args.plan:
        ds, stages = item.split(":")
        info, user_id = prepare(args, ds)
        results["datasets"].append(info)
        for st in [int(x) for x in stages.split(",")]:
            info["stages"].append(run_stage(args, st, user_id))
            with open(path, "w") as f:
                json.dump(results, f, ensure_ascii=False, indent=1)
        set_index(args.schema, ds == "base")  # base 는 schema.sql 과 같은 상태(인덱스 있음)로 복원
    print("saved", path)


if __name__ == "__main__":
    main()
