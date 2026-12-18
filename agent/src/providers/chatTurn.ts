import type OpenAI from "openai";

/** Uma chamada de ferramenta como o modelo pediu. `extra` guarda campos fora do padrão (Gemini: extra_content com a thought_signature). */
export interface TurnCall {
  id: string;
  name: string;
  arguments: string;
  extra?: Record<string, unknown>;
}

/** Resultado de uma rodada de Chat Completions, vinda de stream ou de resposta completa. */
export interface Turn {
  text: string;
  calls: TurnCall[];
  finishReason: string | null;
  /** Tipos de evento do stream e quantos de cada. */
  events: Record<string, number>;
  /** Erro que veio no corpo/stream mesmo com HTTP 200. */
  streamError?: unknown;
  /** Tokens da rodada, quando o provedor informa (no stream, só com stream_options.include_usage). `cost` = custo real (OpenRouter). */
  usage?: { inputTokens?: number; outputTokens?: number; costUsd?: number };
}

/** Lê o campo `usage` de uma resposta ou chunk da Chat Completions (só números). */
export function readUsage(raw: unknown): Turn["usage"] {
  if (!isObj(raw)) return undefined;
  const num = (v: unknown) => (typeof v === "number" && Number.isFinite(v) ? v : undefined);
  return { inputTokens: num(raw.prompt_tokens), outputTokens: num(raw.completion_tokens), costUsd: num(raw.cost) };
}

type Obj = Record<string, unknown>;
const isObj = (v: unknown): v is Obj => typeof v === "object" && v !== null && !Array.isArray(v);

/** Campos de uma chamada que não fazem parte do padrão da OpenAI e precisam voltar no turno seguinte (thought_signature). */
function extraOf(call: Obj): Record<string, unknown> | undefined {
  const extra: Record<string, unknown> = {};
  for (const [k, v] of Object.entries(call)) {
    if (k === "id" || k === "type" || k === "function" || k === "index") continue;
    extra[k] = v;
  }
  return Object.keys(extra).length > 0 ? extra : undefined;
}

function mergeExtra(into: Record<string, unknown> | undefined, add: Record<string, unknown> | undefined): Record<string, unknown> | undefined {
  if (!add) return into;
  const out = { ...(into ?? {}) };
  for (const [k, v] of Object.entries(add)) {
    out[k] = isObj(v) && isObj(out[k]) ? { ...(out[k] as Obj), ...v } : v;
  }
  return out;
}

/**
 * Junta os pedaços do stream. Cuidados com o Gemini: várias chamadas chegam com o mesmo `index`, o id pode vir vazio e a
 * thought_signature vem em `extra_content`. Erro dentro do stream (chunk com `error`) é devolvido em `streamError`.
 */
export async function collectStream(stream: AsyncIterable<unknown>, onText?: (text: string) => void): Promise<Turn> {
  const turn: Turn = { text: "", calls: [], finishReason: null, events: {} };
  const slots = new Map<number, TurnCall>();
  const count = (k: string) => { turn.events[k] = (turn.events[k] ?? 0) + 1; };
  for await (const raw of stream) {
    if (!isObj(raw)) { count("invalido"); continue; }
    if (raw.error !== undefined) { count("erro"); turn.streamError = raw.error; break; }
    count("chunk");
    if (isObj(raw.usage)) turn.usage = readUsage(raw.usage);
    const choice = Array.isArray(raw.choices) ? raw.choices[0] : undefined;
    if (!isObj(choice)) { count("sem_choices"); continue; }
    const delta = isObj(choice.delta) ? choice.delta : {};
    if (typeof delta.content === "string" && delta.content) { turn.text += delta.content; count("texto"); onText?.(delta.content); }
    if (Array.isArray(delta.tool_calls)) {
      for (const d of delta.tool_calls) {
        if (!isObj(d)) continue;
        count("ferramenta");
        const fn = isObj(d.function) ? d.function : {};
        const index = typeof d.index === "number" ? d.index : 0;
        const name = typeof fn.name === "string" ? fn.name : "";
        let slot = slots.get(index);
        // Um nome novo num índice que já tem nome = outra chamada (o Gemini repete o índice)
        if (slot && name && slot.name && (typeof d.id !== "string" || d.id !== slot.id || name !== slot.name)) {
          slots.delete(index);
          turn.calls.push(slot);
          slot = undefined;
        }
        if (!slot) {
          slot = { id: typeof d.id === "string" ? d.id : "", name: "", arguments: "" };
          slots.set(index, slot);
        } else if (typeof d.id === "string" && d.id && !slot.id) {
          slot.id = d.id;
        }
        if (name) slot.name = name;
        if (typeof fn.arguments === "string") slot.arguments += fn.arguments;
        slot.extra = mergeExtra(slot.extra, extraOf(d));
      }
    }
    if (typeof choice.finish_reason === "string" && choice.finish_reason) turn.finishReason = choice.finish_reason;
  }
  for (const slot of slots.values()) turn.calls.push(slot);
  return turn;
}

/** Resposta completa (sem stream) no mesmo formato. Corpo com `error`, ou sem `choices`, vira `streamError`/sem texto. */
export function turnFromResponse(response: unknown): Turn {
  const turn: Turn = { text: "", calls: [], finishReason: null, events: {} };
  if (!isObj(response)) { turn.streamError = "resposta fora do formato"; return turn; }
  if (response.error !== undefined) { turn.streamError = response.error; turn.events.erro = 1; return turn; }
  if (isObj(response.usage)) turn.usage = readUsage(response.usage);
  const choice = Array.isArray(response.choices) ? response.choices[0] : undefined;
  if (!isObj(choice)) { turn.events.sem_choices = 1; return turn; }
  const msg = isObj(choice.message) ? choice.message : {};
  turn.text = typeof msg.content === "string" ? msg.content : "";
  if (Array.isArray(msg.tool_calls)) {
    for (const c of msg.tool_calls) {
      if (!isObj(c) || (c.type !== undefined && c.type !== "function") || !isObj(c.function)) continue;
      turn.calls.push({
        id: typeof c.id === "string" ? c.id : "",
        name: typeof c.function.name === "string" ? c.function.name : "",
        arguments: typeof c.function.arguments === "string" ? c.function.arguments : "",
        extra: extraOf(c),
      });
    }
  }
  turn.finishReason = typeof choice.finish_reason === "string" ? choice.finish_reason : null;
  return turn;
}

/** A chamada como vai de volta na mensagem do assistente (com a assinatura de pensamento, se houver). */
export function callToMessage(c: TurnCall): OpenAI.Chat.Completions.ChatCompletionMessageFunctionToolCall {
  return {
    id: c.id,
    type: "function",
    function: { name: c.name, arguments: c.arguments },
    ...(c.extra ?? {}),
  } as OpenAI.Chat.Completions.ChatCompletionMessageFunctionToolCall;
}

/** Por que a rodada não trouxe nada utilizável, em português (para o aviso ⚠️ e o diagnóstico). */
export function emptyReason(turn: Turn, afterTools: boolean): string {
  const fr = turn.finishReason;
  const base =
    fr === "length" ? "o limite de tokens acabou antes de gerar texto (finish_reason=length)"
    : fr === "content_filter" ? "bloqueado pelo filtro de conteúdo do provedor (finish_reason=content_filter)"
    : fr === null ? "a resposta terminou sem texto e sem finish_reason"
    : `a resposta veio sem texto (finish_reason=${fr})`;
  return afterTools ? `${base}, depois de usar ferramentas` : base;
}
