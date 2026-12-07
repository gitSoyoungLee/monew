import axios from "axios";
import { authSession } from "@/features/auth/utils/authSession";

export const http = axios.create({
  baseURL: "/api",
  headers: { "Content-Type": "application/json" },
  paramsSerializer: {
    indexes: null,
  },
});

/*
 * 백엔드 호환:
 * - 백엔드는 /api/** 요청에 Monew-Request-User-Id 헤더를 요구합니다. 헤더를 직접 넣지 않은 API(출처 목록, 활동 내역 등)에
 *   로그인한 사용자 ID 를 붙입니다.
 * - 빈 문자열 쿼리 파라미터(publishDateFrom= 등)는 백엔드에서 날짜/UUID 변환 오류(500)가 나므로 보내지 않습니다.
 */
http.interceptors.request.use((cfg) => {
  const userId = authSession.read()?.id;
  if (userId && !cfg.headers.has("Monew-Request-User-ID")) {
    cfg.headers.set("Monew-Request-User-ID", userId);
  }
  if (cfg.params && typeof cfg.params === "object") {
    cfg.params = Object.fromEntries(
      Object.entries(cfg.params as Record<string, unknown>).filter(
        ([, v]) => v !== "" && v !== null && v !== undefined,
      ),
    );
  }
  return cfg;
});

if (import.meta.env.DEV) {
  http.interceptors.request.use((cfg) => {
    console.log(
      `[REQ] ${cfg.method?.toUpperCase()} ${cfg.baseURL}${cfg.url}`,
      cfg.data,
    );
    return cfg;
  });
  http.interceptors.response.use(
    (res) => {
      console.log(`[RES] ${res.status} ${res.config.url}`, res.data);
      return res;
    },
    (err) => {
      console.warn(
        `[ERR] ${err?.response?.status} ${err?.config?.url}`,
        err?.response?.data,
      );
      return Promise.reject(err);
    },
  );
}
