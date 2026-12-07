/* NotificationsProvider
 - 알림 상태를 앱 전체에서 한 곳에서 관리합니다. (종 버튼과 알림 패널이 같은 상태를 봅니다)
 - 로그인한 동안 SSE 연결을 하나만 유지하고, 새 알림이 오면 목록/총 개수를 갱신하고 토스트를 띄웁니다.
 - SSE 가 연결/재연결되면 목록을 다시 불러와 끊겨 있던 동안의 알림을 따라잡습니다.
 - SSE 를 쓸 수 없으면(onFatal) 30초 폴링으로 대체합니다.
 */

import {
  useCallback,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from "react";
import { toast } from "react-toastify";
import type { NotificationId, UserId } from "@/types/ids";
import type {
  GetNotificationsResponse,
  NotificationsItem,
} from "@/api/notifications/types";
import {
  checkAllNotifications,
  checkNotifications,
  getNotifications,
} from "@/api/notifications";
import { subscribeNotifications } from "@/api/notifications/stream";
import { normalizeNotification } from "@/api/notifications/types";
import { normalizeError } from "@/shared/lib/normalizeError";
import { useAuthInfo } from "@/features/auth/hooks/useAuthInfo";
import {
  NotificationsContext,
  type NotificationsContextValue,
} from "@/features/notifications/NotificationsContext";

const PAGE_SIZE = 20;
const FALLBACK_POLL_MS = 30_000;

export function NotificationsProvider({ children }: { children: ReactNode }) {
  const { userId } = useAuthInfo();

  const [items, setItems] = useState<NotificationsItem[]>([]);
  const [total, setTotal] = useState(0);
  const [hasNext, setHasNext] = useState(false);
  const [nextCursor, setNextCursor] = useState<string | null>(null);
  const [nextAfter, setNextAfter] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  // SSE 콜백 안에서 최신 상태를 읽기 위한 ref
  const hasNextRef = useRef(hasNext);
  hasNextRef.current = hasNext;
  const itemsRef = useRef(items);
  itemsRef.current = items;

  const applyPage = (page: GetNotificationsResponse) => {
    setItems(page.content);
    setTotal(page.totalElements);
    setHasNext(page.hasNext);
    setNextCursor(page.nextCursor);
    setNextAfter(page.nextAfter);
  };

  const refresh = useCallback(async () => {
    if (!userId) return;
    setError(null);
    setLoading(true);
    try {
      applyPage(await getNotifications({ limit: PAGE_SIZE }, userId));
    } catch (e) {
      setError(normalizeError(e).message);
    } finally {
      setLoading(false);
    }
  }, [userId]);

  const fetchMore = useCallback(async () => {
    if (!userId || !hasNext || loading) return;
    setLoading(true);
    try {
      const page = await getNotifications(
        {
          limit: PAGE_SIZE,
          cursor: nextCursor || undefined,
          after: nextAfter || undefined,
        },
        userId,
      );
      setItems((prev) => {
        const seen = new Set(prev.map((n) => n.id));
        return [...prev, ...page.content.filter((n) => !seen.has(n.id))];
      });
      setTotal(page.totalElements);
      setHasNext(page.hasNext);
      setNextCursor(page.nextCursor);
      setNextAfter(page.nextAfter);
    } catch (e) {
      setError(normalizeError(e).message);
    } finally {
      setLoading(false);
    }
  }, [userId, hasNext, loading, nextCursor, nextAfter]);

  const confirmOne = useCallback(
    async (id: NotificationId) => {
      if (!userId) return;
      // 낙관적 제거 + 실패 시 동기화
      const snapshot = { items, total };
      setItems((prev) => prev.filter((n) => n.id !== id));
      setTotal((t) => Math.max(0, t - 1));
      try {
        await checkNotifications(id, userId);
      } catch (e) {
        setItems(snapshot.items);
        setTotal(snapshot.total);
        setError(normalizeError(e).message);
      }
    },
    [items, total, userId],
  );

  const confirmAll = useCallback(async () => {
    if (!userId) return;
    const snapshot = { items, total, hasNext, nextCursor, nextAfter };
    setItems([]);
    setTotal(0);
    setHasNext(false);
    setNextCursor(null);
    setNextAfter(null);
    try {
      await checkAllNotifications(userId);
    } catch (e) {
      setItems(snapshot.items);
      setTotal(snapshot.total);
      setHasNext(snapshot.hasNext);
      setNextCursor(snapshot.nextCursor);
      setNextAfter(snapshot.nextAfter);
      setError(normalizeError(e).message);
    }
  }, [items, total, hasNext, nextCursor, nextAfter, userId]);

  // 새 알림 수신: 중복 제거 후 목록 끝에 추가(서버 정렬이 오래된 순), 아직 안 불러온 페이지가 있으면 개수만 증가
  const onNotification = useCallback((raw: NotificationsItem) => {
    const item = normalizeNotification(raw);
    if (itemsRef.current.some((n) => n.id === item.id)) return; // 재연결 직후 목록 조회와 겹친 경우
    if (!hasNextRef.current) {
      setItems((prev) =>
        prev.some((n) => n.id === item.id) ? prev : [...prev, item],
      );
    }
    setTotal((t) => t + 1);
    toast.info(item.content, { toastId: item.id });
  }, []);

  useEffect(() => {
    if (!userId) {
      setItems([]);
      setTotal(0);
      setHasNext(false);
      return;
    }

    let pollTimer: ReturnType<typeof setInterval> | null = null;
    const unsubscribe = subscribeNotifications(userId as UserId, {
      onConnected: () => void refresh(),
      onNotification,
      onFatal: () => {
        void refresh();
        pollTimer = setInterval(() => void refresh(), FALLBACK_POLL_MS);
      },
    });

    return () => {
      unsubscribe();
      if (pollTimer) clearInterval(pollTimer);
    };
  }, [userId, refresh, onNotification]);

  const value = useMemo<NotificationsContextValue>(
    () => ({
      items,
      total,
      hasNext,
      loading,
      error,
      refresh,
      fetchMore,
      confirmOne,
      confirmAll,
    }),
    [
      items,
      total,
      hasNext,
      loading,
      error,
      refresh,
      fetchMore,
      confirmOne,
      confirmAll,
    ],
  );

  return (
    <NotificationsContext.Provider value={value}>
      {children}
    </NotificationsContext.Provider>
  );
}
