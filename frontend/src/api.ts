import { reactive } from "vue";
import type { Me } from "./types";

export const session = reactive({ me: null as Me | null, demo: false, loaded: false });

export class ApiError extends Error {
  constructor(message: string, public status: number, public data: Record<string, unknown>) {
    super(message);
  }
}

function token() {
  return decodeURIComponent(document.cookie.match(/(?:^|; )XSRF-TOKEN=([^;]*)/)?.[1] ?? "");
}

export async function api<T = unknown>(path: string, body?: unknown, method = body === undefined ? "GET" : "POST"): Promise<T> {
  let r: Response;
  try {
    r = await fetch("/api" + path, {
      method,
      headers: { ...(body === undefined ? {} : { "Content-Type": "application/json" }), ...(method === "GET" ? {} : { "X-XSRF-TOKEN": token() }) },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  } catch {
    throw new ApiError("连不上服务，请看看 start.cmd 的窗口还开着没有", 0, {});
  }
  const raw = await r.text();
  let data: Record<string, unknown> = {};
  try {
    data = raw ? JSON.parse(raw) : {};
  } catch { /* 不是 JSON，下面按状态码报错 */ }
  if (r.ok) return data as T;
  if (r.status === 401 && session.me) {
    session.me = null;
    location.hash = "#/login";
  }
  throw new ApiError((data.error as string) || `出错了（${r.status}）`, r.status, data);
}

export async function loadSession() {
  const r = await api<{ me: Me | null; demo: boolean }>("/me");
  Object.assign(session, r, { loaded: true });
}
