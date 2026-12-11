#!/usr/bin/env python3
"""워밍업 횟수 효과 확인: 같은 앱 프로세스에서 2단계(IN, 캐시 X, 인덱스 X)를
워밍업 5회 후 10회 -> (추가 195회, 누적 워밍업 200회) 후 10회로 연속 측정. 데이터셋 2개를 한 실행에서."""
import json, os, statistics
import measure as m
import remeasure as r

out = {"env": m.env_info(), "datasets": []}
for ds, schema in (("base", "public"), ("prev", "bench")):
    r.set_index(schema, False)
    user = (m.psql("SELECT id FROM public.users WHERE nickname = 'user1';").strip()
            if ds == "base" else "00000000-0000-0000-0000-000000000001")
    extra = ["--monew.bench.list-mode=in"]
    if schema != "public":
        extra.append("--spring.datasource.url=jdbc:postgresql://localhost:5432/monew?currentSchema=bench,public")
    app = m.App("none", os.path.join(m.ROOT, "perf", "results", "app-warmup-%s.log" % ds), extra)
    app.start()
    res = {"dataset": ds}
    try:
        c = m.Client(user)
        done = 0
        for target in (5, 200):
            while done < target:
                m.one_request(app, c); done += 1
            s = [m.one_request(app, c) for _ in range(10)]
            done += 10
            sm = r.summary(s)
            res["warmup_%d" % target] = sm
            print("%s warmup %3d: client avg %.2f (min %.2f max %.2f) query %.2f count %s" % (
                ds, target, sm["client_ms"]["avg"], sm["client_ms"]["min"], sm["client_ms"]["max"],
                sm["query_ms"]["avg"], sm["query_count"]), flush=True)
    finally:
        app.stop()
    r.set_index(schema, ds == "base")
    out["datasets"].append(res)
with open(os.path.join(m.ROOT, "perf", "results", "results-warmup-check.json"), "w") as f:
    json.dump(out, f, ensure_ascii=False, indent=1)
