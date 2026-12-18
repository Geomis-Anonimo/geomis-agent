/**
 * Resposta do agente ao vivo (REGRAS.md 11.5): lógica pura, sem React nem rede, para a tela e os testes.
 * O backend numera cada evento (seq). A tela guarda o último seq aplicado e ignora o que já viu: reconectar
 * pedindo "depois do seq N" nunca duplica nem pula trecho.
 */

export type TurnEvent = { seq: number; type: "delta" | "step" | "done"; text?: string; id?: string; state?: string };

export type StepState = "start" | "ok" | "erro";
export type TurnItem =
  | { kind: "text"; text: string }
  | { kind: "step"; id: string; label: string; state: StepState };

/** Como a resposta está agora: linha do tempo (textos e etapas) e, depois do fim, o desfecho. */
export type TurnView = {
  lastSeq: number;
  items: TurnItem[];
  /** status = done | error | stopped | timeout; reply = a resposta final (ou o aviso ⚠️). */
  done: null | { status: string; reply: string };
};

export const emptyTurn: TurnView = { lastSeq: 0, items: [], done: null };

function stepState(s: string | undefined): StepState {
  return s === "ok" || s === "erro" ? s : "start";
}

/** Aplica um evento. Evento já visto (seq <= lastSeq) é ignorado: nada duplica. */
export function applyEvent(v: TurnView, ev: TurnEvent): TurnView {
  if (ev.seq <= v.lastSeq) return v;
  if (ev.type === "done") return { ...v, lastSeq: ev.seq, done: { status: ev.state ?? "done", reply: ev.text ?? "" } };
  if (ev.type === "delta") {
    const last = v.items[v.items.length - 1];
    const items = last?.kind === "text"
      ? [...v.items.slice(0, -1), { kind: "text" as const, text: last.text + (ev.text ?? "") }]
      : [...v.items, { kind: "text" as const, text: ev.text ?? "" }];
    return { ...v, lastSeq: ev.seq, items };
  }
  if (ev.type === "step" && ev.id) {
    const id = ev.id;
    const state = stepState(ev.state);
    const at = v.items.findIndex((i) => i.kind === "step" && i.id === id);
    const item: TurnItem = { kind: "step", id, label: ev.text ?? "", state };
    const items = at >= 0 ? v.items.map((i, n) => (n === at ? item : i)) : [...v.items, item];
    return { ...v, lastSeq: ev.seq, items };
  }
  return { ...v, lastSeq: ev.seq };
}

export type SseParsed = { events: TurnEvent[]; idle: boolean; reconnect: boolean; rest: string };

/** Lê quadros SSE de um pedaço de texto; `rest` é o quadro incompleto, para juntar com o próximo pedaço. */
export function parseSse(buffer: string): SseParsed {
  const text = buffer.replace(/\r\n/g, "\n");
  const frames = text.split("\n\n");
  const rest = frames.pop() ?? "";
  const out: SseParsed = { events: [], idle: false, reconnect: false, rest };
  for (const frame of frames) {
    let type = "";
    const data: string[] = [];
    for (const line of frame.split("\n")) {
      if (line.startsWith("event:")) type = line.slice(6).trim();
      else if (line.startsWith("data:")) data.push(line.slice(5).replace(/^ /, ""));
    }
    if (type === "idle") out.idle = true;
    else if (type === "reconnect") out.reconnect = true;
    else if (type === "delta" || type === "step" || type === "done") {
      try {
        const e = JSON.parse(data.join("\n")) as TurnEvent;
        if (typeof e.seq === "number") out.events.push({ ...e, type });
      } catch {
        // quadro corrompido: pula; a próxima conexão pede de novo a partir do último seq aplicado
      }
    }
  }
  return out;
}

/** Espera antes de reconectar: 1 s, 2 s, 4 s, 8 s, 15 s. */
export function backoffMs(attempt: number): number {
  return Math.min(15_000, 1000 * 2 ** Math.max(0, attempt));
}

/** Quantas quedas seguidas (sem receber nada) até desistir do SSE e passar a consultar a cada poucos segundos. */
export const MAX_SSE_FAILURES = 4;
export const POLL_MS = 3000;
/** Sem nenhum byte (nem keep-alive, que vem a cada 15 s) por este tempo: a conexão morreu, reconecta. */
export const SILENCE_MS = 45_000;
/** Consultas seguidas que falharam até dizer que perdeu a conexão com o servidor. */
export const MAX_POLL_FAILURES = 20;

/** Linha da lista "Ver etapas": ✅ / ⚠️ / 🔧 + texto. */
export function stepIcon(state: StepState): string {
  return state === "ok" ? "✅" : state === "erro" ? "⚠️" : "🔧";
}

/** Etapas guardadas com a resposta (JSON do backend). Formato inválido = sem etapas. */
export function parseSteps(json: string | null | undefined): TurnItem[] {
  if (!json) return [];
  try {
    const raw = JSON.parse(json) as Array<{ k?: string; t?: string; id?: string; s?: string }>;
    if (!Array.isArray(raw)) return [];
    return raw.flatMap((r): TurnItem[] =>
      r.k === "step" && typeof r.id === "string" ? [{ kind: "step", id: r.id, label: String(r.t ?? ""), state: stepState(r.s) }]
      : r.k === "text" && typeof r.t === "string" ? [{ kind: "text", text: r.t }]
      : []);
  } catch {
    return [];
  }
}
