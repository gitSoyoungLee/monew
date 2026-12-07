import type { NotificationId, UserId, UUID } from "@/types/ids";

export type NotificationsItem = {
  id: NotificationId;
  createdAt: string;
  updatedAt: string;
  confirmed: boolean;
  userId: UserId;
  content: string;
  resourceType: "interest" | "comment";
  resourceId: UUID;
};

/* 알림 목록 조회 */
export type GetNotificationsParams = {
  cursor?: string;
  after?: string;
  limit: number;
};

/* 알림 목록 조회 */
export type GetNotificationsResponse = {
  content: NotificationsItem[];
  nextCursor: string | null;
  nextAfter: string | null;
  size: number;
  totalElements: number;
  hasNext: boolean;
};

/* 서버 enum(INTEREST/COMMENT)을 화면에서 쓰는 소문자로 맞춥니다 */
export function normalizeNotification(
  item: NotificationsItem,
): NotificationsItem {
  return {
    ...item,
    resourceType: String(
      item.resourceType,
    ).toLowerCase() as NotificationsItem["resourceType"],
  };
}
