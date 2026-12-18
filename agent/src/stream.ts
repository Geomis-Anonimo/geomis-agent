import type { ServerResponse } from "node:http";
import type { ChatResult, StreamEvent } from "./types.js";

/** Intervalo do keep-alive: o backend e qualquer proxy no caminho veem tráfego mesmo com o modelo "pensando" ou uma ferramenta demorando. */
export const HEARTBEAT_MS = 10_000;

/**
 * Responde em NDJSON (uma linha JSON por evento): `delta` e `step` enquanto a execução anda, `ping` de tempos em tempos
 * e, no fim, `result` com o ChatResult (o mesmo corpo da resposta sem stream). Se o backend fechar a conexão antes do fim,
 * a execução é abortada (nada continua gastando token sem ninguém para receber).
 */
export async function streamChat(
  res: ServerResponse,
  controller: AbortController,
  run: (onEvent: (e: StreamEvent) => void) => Promise<ChatResult>,
  heartbeatMs = HEARTBEAT_MS,
): Promise<void> {
  res.writeHead(200, { "Content-Type": "application/x-ndjson; charset=utf-8", "Cache-Control": "no-store", "X-Accel-Buffering": "no" });
  const write = (o: unknown) => {
    if (!res.writableEnded && !res.destroyed) res.write(JSON.stringify(o) + "\n");
  };
  write({ t: "ping" });
  const timer = setInterval(() => write({ t: "ping" }), heartbeatMs);
  res.on("close", () => {
    clearInterval(timer);
    if (!res.writableEnded) controller.abort();
  });
  try {
    const result = await run((e) => write(e));
    write({ t: "result", ...result });
  } catch (e) {
    console.error("Erro no agente (stream):", e);
    write({ t: "result", reply: "Erro interno no agente.", provider: "claude", error: true });
  } finally {
    clearInterval(timer);
    res.end();
  }
}
