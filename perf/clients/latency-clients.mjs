// 알림 전달 지연 측정용 가상 클라이언트
//
// 사용법:
//   node latency-clients.mjs --mode=poll|sse --users=perf/results/users.txt \
//        --expected=5000 --timeout=600 --out=perf/results/received-poll.csv
//
//  * poll: 현재 배포된 프론트처럼 10초마다 GET /api/notifications 로 새 알림을 확인
//          (클라이언트마다 시작 시점을 0~10초 사이로 분산)
//  * sse : GET /api/notifications/subscribe 로 연결해 'notification' 이벤트를 받음
//          (연결/재연결 시 목록 API 로 한 번 따라잡기 – 실제 프론트 설계와 동일)
//
// 출력 CSV: notification_id,user_id,received_at_ms
// 지연 = received_at_ms - (원인 기사 저장 시각) 은 analyze.sql 에서 계산한다.

import { readFileSync, writeFileSync } from "node:fs";

const args = Object.fromEntries(
  process.argv.slice(2).map((a) => {
    const [k, v] = a.replace(/^--/, "").split("=");
    return [k, v ?? "true"];
  }),
);

const BASE = args.base ?? "http://localhost:8080";
const MODE = args.mode ?? "poll";
const POLL_MS = Number(args.pollMs ?? 10_000);
const EXPECTED = Number(args.expected ?? 0);
const TIMEOUT_S = Number(args.timeout ?? 600);
const OUT = args.out ?? `received-${MODE}.csv`;
const userIds = readFileSync(args.users, "utf8").split(/\s+/).filter(Boolean);

const received = new Map(); // notificationId -> { userId, at }
let pollRequests = 0;
let pollErrors = 0;
let sseConnects = 0;
let sseErrors = 0;
let stopping = false;

function record(userId, id) {
  if (!received.has(id)) received.set(id, { userId, at: Date.now() });
}

async function fetchUnseen(userId, state) {
  // 커서(마지막으로 본 createdAt) 이후 미확인 알림을 hasNext 가 끝날 때까지 페이지 조회
  let hasNext = true;
  while (hasNext && !stopping) {
    const qs = new URLSearchParams({ limit: "50" });
    if (state.cursor) {
      qs.set("cursor", state.cursor);
      qs.set("after", state.cursor);
    }
    pollRequests++;
    const res = await fetch(`${BASE}/api/notifications?${qs}`, {
      headers: { "Monew-Request-User-Id": userId },
    });
    if (!res.ok) {
      pollErrors++;
      return;
    }
    const page = await res.json();
    for (const n of page.content) {
      record(userId, n.id);
      state.cursor = n.createdAt;
    }
    hasNext = page.hasNext && page.content.length > 0;
  }
}

async function pollClient(userId) {
  const state = { cursor: null };
  await sleep(Math.random() * POLL_MS);
  while (!stopping) {
    const started = Date.now();
    try {
      await fetchUnseen(userId, state);
    } catch {
      pollErrors++;
    }
    await sleep(Math.max(0, POLL_MS - (Date.now() - started)));
  }
}

async function sseClient(userId) {
  const state = { cursor: null };
  while (!stopping) {
    const ctrl = new AbortController();
    try {
      const res = await fetch(`${BASE}/api/notifications/subscribe`, {
        headers: { "Monew-Request-User-Id": userId, Accept: "text/event-stream" },
        signal: ctrl.signal,
      });
      if (!res.ok) throw new Error(`status ${res.status}`);
      sseConnects++;
      void fetchUnseen(userId, state).catch(() => pollErrors++); // 연결 시 따라잡기
      const decoder = new TextDecoder();
      let buf = "";
      for await (const chunk of res.body) {
        if (stopping) break;
        buf += decoder.decode(chunk, { stream: true });
        let idx;
        while ((idx = buf.indexOf("\n\n")) >= 0) {
          const raw = buf.slice(0, idx);
          buf = buf.slice(idx + 2);
          let event = "message";
          let data = "";
          for (const line of raw.split("\n")) {
            if (line.startsWith("event:")) event = line.slice(6).trim();
            else if (line.startsWith("data:")) data += line.slice(5).trim();
          }
          if (event === "notification" && data) {
            const n = JSON.parse(data);
            record(userId, n.id);
          }
        }
      }
    } catch {
      if (!stopping) sseErrors++;
    } finally {
      ctrl.abort();
    }
    if (!stopping) await sleep(1000 + Math.random() * 2000);
  }
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const startedAt = Date.now();
const runner = MODE === "sse" ? sseClient : pollClient;
userIds.forEach((u) => void runner(u));
console.log(`[clients] mode=${MODE} users=${userIds.length} expected=${EXPECTED}`);

const ticker = setInterval(() => {
  const elapsed = ((Date.now() - startedAt) / 1000).toFixed(0);
  console.log(
    `[clients] t=${elapsed}s received=${received.size}/${EXPECTED} ` +
      `pollReq=${pollRequests} pollErr=${pollErrors} sseConn=${sseConnects} sseErr=${sseErrors}`,
  );
  const done = EXPECTED > 0 && received.size >= EXPECTED;
  const timedOut = Date.now() - startedAt > TIMEOUT_S * 1000;
  if (done || timedOut) finish(timedOut ? "timeout" : "done");
}, 1000);

process.on("SIGTERM", () => finish("signal"));
process.on("SIGINT", () => finish("signal"));

function finish(reason) {
  if (stopping) return;
  stopping = true;
  clearInterval(ticker);
  const lines = ["notification_id,user_id,received_at_ms"];
  for (const [id, v] of received) lines.push(`${id},${v.userId},${v.at}`);
  writeFileSync(OUT, lines.join("\n") + "\n");
  const elapsed = (Date.now() - startedAt) / 1000;
  console.log(
    `[clients] finished(${reason}) received=${received.size} ` +
      `pollRequests=${pollRequests} (${(pollRequests / elapsed).toFixed(1)}/s) ` +
      `pollErrors=${pollErrors} sseConnects=${sseConnects} sseErrors=${sseErrors} → ${OUT}`,
  );
  process.exit(0);
}
