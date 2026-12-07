import { createContext } from "react";
import type { NotificationId } from "@/types/ids";
import type { NotificationsItem } from "@/api/notifications/types";

export type NotificationsContextValue = {
  items: NotificationsItem[];
  total: number;
  hasNext: boolean;
  loading: boolean;
  error: string | null;
  refresh: () => Promise<void>;
  fetchMore: () => Promise<void>;
  confirmOne: (id: NotificationId) => Promise<void>;
  confirmAll: () => Promise<void>;
};

export const NotificationsContext =
  createContext<NotificationsContextValue | null>(null);
