import { backoffMs, MAX_POLL_FAILURES, MAX_SSE_FAILURES, parseSse, POLL_MS, SILENCE_MS, type TurnEvent } from "./turn";

export type FollowResult = "done" | "idle" | "lost" | "aborted";

export type FollowDeps = {
  fetchFn?: typeof fetch;
  sleep?: (ms: number, signal: AbortSignal) => Promise<void>;
  silenceMs?: number;
  pollMs?: number;
};

const sleepDefault = (ms: number, signal: AbortSignal) =>
  new Promise<void>((ok) => {
    if (signal.aborted) return ok();
    const t = setTimeout(ok, ms);
    signal.addEventListener("abort", () => { clearTimeout(t); ok(); }, { once: true });
  });

/**
 * Acompanha o turno de uma conversa até o fim: SSE; se cair, reconecta sozinho (backoff) pedindo só o que veio depois
 * do último evento recebido; em último caso, consulta a cada poucos segundos. Nunca fica esperando sem fim:
 * termina em "done" (evento final), "idle" (nada rodando; recarregue as mensagens), "lost" (servidor inalcançável)
 * ou "aborted" (a tela soltou o acompanhamento; a geração continua no servidor).
 */
export async function followTurn(
  conversation: string,
  after: number,
  onEvent: (e: TurnEvent) => void,
  signal: AbortSignal,
  deps: FollowDeps = {},
): Promise<FollowResult> {
  const doFetch = deps.fetchFn ?? fetch;
  const sleep = deps.sleep ?? sleepDefault;
  const base = `/api/bff/agent/conversations/${conversation}`;
  let cursor = after;
  let failures = 0;

  let fresh = 0; // eventos novos entregues (o que já tinha sido visto não conta)
  const deliver = (events: TurnEvent[]): boolean => {
    let finished = false;
    for (const e of events) {
      if (e.seq <= cursor) continue;
      cursor = e.seq;
      fresh++;
      onEvent(e);
      if (e.type === "done") finished = true;
    }
    return finished;
  };

  while (!signal.aborted && failures < MAX_SSE_FAILURES) {
    const conn = new AbortController();
    const stop = () => conn.abort();
    signal.addEventListener("abort", stop, { once: true });
    let silence: ReturnType<typeof setTimeout> | undefined;
    const arm = () => { clearTimeout(silence); silence = setTimeout(stop, deps.silenceMs ?? SILENCE_MS); };
    const before = fresh;
    let clean = false;
    try {
      const res = await doFetch(`${base}/stream?after=${cursor}`, { signal: conn.signal, headers: { Accept: "text/event-stream" } });
      if (res.status === 401) { window.location.href = "/login"; return "aborted"; }
      if (!res.ok || !res.body) throw new Error(`stream ${res.status}`);
      const reader = res.body.getReader();
      const dec = new TextDecoder();
      let buf = "";
      arm();
      for (;;) {
        const { value, done } = await reader.read();
        if (done) break;
        arm();
        buf += dec.decode(value, { stream: true });
        const p = parseSse(buf);
        buf = p.rest;
        if (deliver(p.events)) return "done";
        if (p.idle) return "idle";
        if (p.reconnect) { clean = true; break; } // o servidor encerra a cada ~4 min: reabre na hora, sem contar como falha
      }
      // Fechou sem o evento final: se trouxe algo novo (ou foi o fim combinado) reabre já; senão conta como falha
      failures = clean || fresh > before ? 0 : failures + 1;
      if (failures > 0 && failures < MAX_SSE_FAILURES) await sleep(backoffMs(failures - 1), signal);
    } catch {
      if (signal.aborted) return "aborted";
      failures = fresh > before ? 0 : failures + 1;
      if (failures < MAX_SSE_FAILURES) await sleep(backoffMs(failures - 1), signal);
    } finally {
      clearTimeout(silence);
      signal.removeEventListener("abort", stop);
    }
  }
  if (signal.aborted) return "aborted";

  // Último recurso: polling
  let pollFailures = 0;
  while (!signal.aborted) {
    try {
      const res = await doFetch(`${base}/turn?after=${cursor}`, { signal });
      if (res.status === 401) { window.location.href = "/login"; return "aborted"; }
      if (!res.ok) throw new Error(`turn ${res.status}`);
      const body = (await res.json()) as { status: string; events: TurnEvent[] };
      pollFailures = 0;
      if (deliver(body.events)) return "done";
      if (body.status === "idle") return "idle";
    } catch {
      if (signal.aborted) return "aborted";
      if (++pollFailures >= MAX_POLL_FAILURES) return "lost";
    }
    await sleep(pollFailures > 0 ? backoffMs(Math.min(pollFailures, 4)) : (deps.pollMs ?? POLL_MS), signal);
  }
  return "aborted";
}
