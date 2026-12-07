import { useContext } from "react";
import {
  NotificationsContext,
  type NotificationsContextValue,
} from "@/features/notifications/NotificationsContext";

/* 알림 상태는 NotificationsProvider 가 한 곳에서 관리합니다. (SSE 연결도 앱 전체에서 하나) */
export const useNotifications = (): NotificationsContextValue => {
  const ctx = useContext(NotificationsContext);
  if (!ctx) {
    throw new Error(
      "useNotifications must be used within NotificationsProvider",
    );
  }
  return ctx;
};
