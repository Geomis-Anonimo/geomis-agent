import "server-only";

const BACKEND_URL = process.env.BACKEND_URL ?? "http://localhost:8080";
const SERVICE_TOKEN = process.env.SERVICE_TOKEN ?? "";

/**
 * Chamada servidor→backend. O backend nunca é exposto ao navegador.
 * Toda chamada leva o X-Service-Token (camada 1) e, quando há sessão, o JWT (camada 2).
 */
export async function backendFetch(
  path: string,
  init: RequestInit & { token?: string; userAgent?: string | null; timeoutMs?: number; clientSignal?: AbortSignal } = {},
) {
  if (SERVICE_TOKEN.length < 32) throw new Error("SERVICE_TOKEN ausente ou curto");
  const { token, userAgent, headers, timeoutMs, clientSignal, ...rest } = init;
  const timeout = AbortSignal.timeout(timeoutMs ?? 30_000);
  return fetch(`${BACKEND_URL}${path}`, {
    ...rest,
    cache: "no-store",
    headers: {
      ...(rest.body ? { "Content-Type": "application/json" } : {}),
      "X-Service-Token": SERVICE_TOKEN,
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...(userAgent ? { "User-Agent": userAgent.slice(0, 250) } : {}),
      ...headers,
    },
    signal: clientSignal ? AbortSignal.any([timeout, clientSignal]) : timeout,
  });
}

/** Bloqueia requisições que mudam estado vindas de outra origem (CSRF). */
export function sameOrigin(req: Request): boolean {
  const origin = req.headers.get("origin");
  if (!origin) return false;
  const host = req.headers.get("x-forwarded-host") ?? req.headers.get("host");
  try {
    return new URL(origin).host === host;
  } catch {
    return false;
  }
}
