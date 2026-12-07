import type { NotificationsItem } from "@/api/notifications/types";
import type { UserId } from "@/types/ids";

/*
 * 알림 실시간 구독 (SSE)
 * - 브라우저 기본 EventSource 는 커스텀 헤더를 보낼 수 없어서 fetch 스트림으로 직접 읽습니다.
 *   (다른 API 와 같은 Monew-Request-User-ID 헤더로 인증)
 * - 연결/재연결 될 때마다 onConnected 를 호출합니다. → 목록을 다시 불러와 끊겨 있던 동안의 알림을 따라잡습니다.
 * - 서버가 보낸 retry 값(1~5초, 서버가 무작위 지정)만큼 기다렸다가 자동으로 재연결합니다.
 * - 탭이 백그라운드로 가면 연결을 닫고, 다시 보이면 재연결합니다.
 * - 401/403/404 처럼 재시도해도 소용없는 응답이면 onFatal 을 호출하고 멈춥니다. (호출 측에서 폴링으로 대체)
 */

type Handlers = {
  onConnected: () => void;
  onNotification: (item: NotificationsItem) => void;
  onFatal: (status: number) => void;
};

const SUBSCRIBE_URL = "/api/notifications/subscribe";
const DEFAULT_RETRY_MS = 3000;
const MAX_RETRY_MS = 30_000;

export function subscribeNotifications(
  userId: UserId,
  handlers: Handlers,
): () => void {
  let closed = false;
  let controller: AbortController | null = null;
  let retryMs = DEFAULT_RETRY_MS;
  let failures = 0;
  let timer: ReturnType<typeof setTimeout> | null = null;

  const scheduleReconnect = () => {
    if (closed || document.hidden) return;
    const backoff = Math.min(
      retryMs * 2 ** Math.min(failures, 3),
      MAX_RETRY_MS,
    );
    timer = setTimeout(connect, backoff);
  };

  const connect = async () => {
    if (closed || document.hidden) return;
    controller = new AbortController();
    try {
      const res = await fetch(SUBSCRIBE_URL, {
        headers: {
          Accept: "text/event-stream",
          "Monew-Request-User-ID": String(userId),
        },
        signal: controller.signal,
        cache: "no-store",
      });
      if (!res.ok || !res.body) {
        if ([400, 401, 403, 404].includes(res.status)) {
          closed = true;
          handlers.onFatal(res.status);
          return;
        }
        throw new Error(`SSE status ${res.status}`);
      }

      failures = 0;
      handlers.onConnected();
      await readStream(res.body, (event, data, retry) => {
        if (retry) retryMs = retry;
        if (event === "notification" && data) {
          handlers.onNotification(JSON.parse(data) as NotificationsItem);
        }
      });
    } catch {
      failures += 1;
    }
    scheduleReconnect();
  };

  const onVisibility = () => {
    if (document.hidden) {
      controller?.abort();
    } else if (!closed) {
      if (timer) clearTimeout(timer);
      void connect();
    }
  };
  document.addEventListener("visibilitychange", onVisibility);

  void connect();

  return () => {
    closed = true;
    if (timer) clearTimeout(timer);
    controller?.abort();
    document.removeEventListener("visibilitychange", onVisibility);
  };
}

/* text/event-stream 파서: 빈 줄로 구분된 블록마다 event/data/retry 를 꺼냅니다. (":" 로 시작하는 하트비트는 무시) */
async function readStream(
  body: ReadableStream<Uint8Array>,
  onEvent: (event: string, data: string, retry?: number) => void,
) {
  const reader = body.getReader();
  const decoder = new TextDecoder();
  let buffer = "";
  for (;;) {
    const { done, value } = await reader.read();
    if (done) return;
    buffer += decoder.decode(value, { stream: true }).replace(/\r\n?/g, "\n");
    let idx: number;
    while ((idx = buffer.indexOf("\n\n")) >= 0) {
      const block = buffer.slice(0, idx);
      buffer = buffer.slice(idx + 2);
      let event = "message";
      const data: string[] = [];
      let retry: number | undefined;
      for (const line of block.split("\n")) {
        if (line.startsWith(":")) continue;
        const sep = line.indexOf(":");
        const field = sep < 0 ? line : line.slice(0, sep);
        const value = sep < 0 ? "" : line.slice(sep + 1).replace(/^ /, "");
        if (field === "event") event = value;
        else if (field === "data") data.push(value);
        else if (field === "retry" && /^\d+$/.test(value))
          retry = Number(value);
      }
      onEvent(event, data.join("\n"), retry);
    }
  }
}
