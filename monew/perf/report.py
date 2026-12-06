#!/usr/bin/env python3
"""results.json -> 마크다운 표 (docs/cache-experiment.md 작성용)"""
import json
import statistics
import sys


def fmean(xs):
    return statistics.fmean(xs)


def round_means(scn, key):
    return [fmean(s[key] for s in r) for r in scn["rounds"]]


def summarize(scn):
    """라운드별 10회 평균을 구하고, 3라운드 중 중앙값 라운드를 대표값으로 쓴다."""
    out = {}
    for key in ("client_ms", "elapsed_ms", "query_ms"):
        rm = round_means(scn, key)
        out[key] = statistics.median(rm)
        out[key + "_rounds"] = rm
    counts = sorted({s["query_count"] for r in scn["rounds"] for s in r})
    out["query_count"] = counts
    return out


def main(path):
    data = json.load(open(path))
    if data.get("mode") == "matrix":
        return matrix(data)
    print("env:", json.dumps(data["env"], ensure_ascii=False))
    for n, res in data["sizes"].items():
        print("\n### n = %s\n" % n)
        print("| 시나리오 | 응답 시간(클라이언트) | 컨트롤러 실행 시간(AOP) | 쿼리 횟수(AOP) | 쿼리 실행 시간 합(AOP) |")
        print("|---|---:|---:|---:|---:|")
        rows = [("캐시 미적용", "no_cache"), ("캐시 미스(Redis)", "redis_miss"),
                ("캐시 적중(Redis)", "redis_hit"), ("캐시 적중(Caffeine, 비교)", "caffeine_hit")]
        sums = {}
        for label, key in rows:
            if key not in res:
                continue
            s = summarize(res[key])
            sums[key] = s
            print("| %s | %.2f ms | %.2f ms | %s회 | %.2f ms |" % (
                label, s["client_ms"], s["elapsed_ms"], "/".join(map(str, s["query_count"])),
                s["query_ms"]))
        print("\n라운드별 10회 평균 (client / elapsed / query_ms):")
        for label, key in rows:
            if key in sums:
                s = sums[key]
                print("- %s: %s / %s / %s" % (
                    label,
                    ", ".join("%.2f" % x for x in s["client_ms_rounds"]),
                    ", ".join("%.2f" % x for x in s["elapsed_ms_rounds"]),
                    ", ".join("%.2f" % x for x in s["query_ms_rounds"])))
        if "no_cache" in sums and "redis_hit" in sums:
            a, b = sums["no_cache"], sums["redis_hit"]
            for key, label in (("client_ms", "응답 시간"), ("elapsed_ms", "컨트롤러 실행 시간"),
                               ("query_ms", "쿼리 실행 시간 합")):
                print("- 개선률(%s, 미적용→Redis 적중) = (%.2f - %.2f) / %.2f × 100 = %.1f%%" % (
                    label, a[key], b[key], a[key], (a[key] - b[key]) / a[key] * 100))
            m = sums["redis_miss"]
            print("- 미스 오버헤드(응답 시간) = (%.2f - %.2f) / %.2f × 100 = %+.1f%%" % (
                m["client_ms"], a["client_ms"], a["client_ms"],
                (m["client_ms"] - a["client_ms"]) / a["client_ms"] * 100))
        for key in ("batch_no_cache", "batch_redis"):
            if key in res:
                b = res[key]
                base = [s["client_ms"] for s in b["baseline"]]
                dur = [s["client_ms"] for s in b["during"]]
                q = statistics.quantiles(dur, n=20) if len(dur) >= 2 else [max(dur)]
                print("- 배치 시뮬(%s): 쓰기 없음 평균 %.2f ms (n=%d, p95 %.2f) / 쓰기 중 평균 %.2f ms "
                      "(n=%d, p95 %.2f, max %.2f), 쓰기 %d건 %.1f초" % (
                          b["label"], fmean(base), len(base),
                          statistics.quantiles(base, n=20)[-1], fmean(dur), len(dur), q[-1],
                          max(dur), b["rows"], b["writer_seconds"]))


def matrix(data):
    """results-comment-index.json (measure.py --matrix) -> 표"""
    print("env:", json.dumps(data["env"], ensure_ascii=False), "n =", data["n"])
    for p in data["passes"]:
        print("\n### pass = %s (상태 순서: %s)\n" % (p["name"], " -> ".join(p["states"])))
        print("| 시나리오 | 응답 시간(클라이언트) | 컨트롤러 실행 시간(AOP) | 쿼리 횟수(AOP) | 쿼리 실행 시간 합(AOP) |")
        print("|---|---:|---:|---:|---:|")
        sums = {}
        for cache_key, cache_label in (("no_cache", "캐시 X"), ("redis_hit", "캐시 적중")):
            for idx_key, idx_label in (("no_index", "인덱스 X"), ("index", "인덱스 O")):
                s = summarize(p["states"][idx_key][cache_key])
                sums[(cache_key, idx_key)] = s
                print("| %s, %s | %.2f ms | %.2f ms | %s회 | %.2f ms |" % (
                    cache_label, idx_label, s["client_ms"], s["elapsed_ms"],
                    "/".join(map(str, s["query_count"])), s["query_ms"]))
        print("\n라운드별 10회 평균 (client / elapsed / query_ms):")
        for (c, i), s in sums.items():
            print("- %s/%s: %s / %s / %s" % (c, i,
                  ", ".join("%.2f" % x for x in s["client_ms_rounds"]),
                  ", ".join("%.2f" % x for x in s["elapsed_ms_rounds"]),
                  ", ".join("%.2f" % x for x in s["query_ms_rounds"])))
        base = sums[("no_cache", "no_index")]
        for key, label in (("client_ms", "응답 시간"), ("query_ms", "쿼리 실행 시간 합")):
            for target in (("redis_hit", "no_index"), ("no_cache", "index"), ("redis_hit", "index")):
                t = sums[target]
                print("- %s 개선률 (캐시X/인덱스X -> %s/%s) = (%.2f - %.2f) / %.2f × 100 = %.1f%%" % (
                    label, target[0], target[1], base[key], t[key], base[key],
                    (base[key] - t[key]) / base[key] * 100))
        for idx_key in ("no_index", "index"):
            st = p["states"][idx_key]
            print("- %s: indexes=%s rows(articles/comments/views)=%s" % (idx_key, st["indexes"], st["rows"]))
        if "comment_write" in p["states"]["no_index"]:
            print("\n댓글 등록 (POST /api/comments, 캐시 미적용 앱):\n")
            print("| 인덱스 | 응답 시간(클라이언트) | 컨트롤러 실행 시간(AOP) | 쿼리 횟수(AOP) | 쿼리 실행 시간 합(AOP) | DB 단독 1만 건 INSERT (5회) |")
            print("|---|---:|---:|---:|---:|---|")
            w = {}
            for idx_key in ("no_index", "index"):
                st = p["states"][idx_key]
                s = summarize(st["comment_write"])
                w[idx_key] = s
                b = st["bulk_insert"]["ms"]
                print("| %s | %.2f ms | %.2f ms | %s회 | %.2f ms | %s ms (중앙값 %.1f) |" % (
                    idx_key, s["client_ms"], s["elapsed_ms"], "/".join(map(str, s["query_count"])),
                    s["query_ms"], ", ".join("%.1f" % x for x in b), statistics.median(b)))
            for idx_key in ("no_index", "index"):
                s = w[idx_key]
                print("- %s rounds: %s / %s / %s" % (idx_key,
                      ", ".join("%.2f" % x for x in s["client_ms_rounds"]),
                      ", ".join("%.2f" % x for x in s["elapsed_ms_rounds"]),
                      ", ".join("%.2f" % x for x in s["query_ms_rounds"])))
            for key in ("client_ms", "query_ms"):
                a, b = w["no_index"][key], w["index"][key]
                print("- 쓰기 %s 변화 = (%.2f - %.2f) / %.2f × 100 = %+.1f%%" % (key, b, a, a, (b - a) / a * 100))
            a = statistics.median(p["states"]["no_index"]["bulk_insert"]["ms"])
            b = statistics.median(p["states"]["index"]["bulk_insert"]["ms"])
            print("- 벌크 INSERT 변화 = (%.1f - %.1f) / %.1f × 100 = %+.1f%%" % (b, a, a, (b - a) / a * 100))


if __name__ == "__main__":
    main(sys.argv[1])
