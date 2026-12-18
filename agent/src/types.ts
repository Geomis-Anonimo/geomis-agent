import type { ChatDiag } from "./diag.js";

export type Provider = "claude" | "openai" | "compat" | "gemini" | "deepseek";

/** Provedores que falam o protocolo Chat Completions da OpenAI (compat usa o endereço do usuário; os outros, o oficial). */
export type ChatCompletionsProvider = "compat" | "gemini" | "deepseek";

/** Endereços oficiais (API compatível com OpenAI). A chave do usuário só vai para estes endereços. */
export const OFFICIAL_BASE_URL: Record<"gemini" | "deepseek", string> = {
  gemini: "https://generativelanguage.googleapis.com/v1beta/openai",
  deepseek: "https://api.deepseek.com",
};

/** Imagem da mensagem atual (o backend já validou formato e tamanho). Só vai para modelos que leem imagem. */
export interface ImageInput {
  mime: "image/jpeg" | "image/png" | "image/gif" | "image/webp";
  /** Base64 puro, sem o prefixo data:. */
  data: string;
}
export const IMAGE_MIMES = ["image/jpeg", "image/png", "image/gif", "image/webp"] as const;

export function dataUrl(img: ImageInput): string {
  return `data:${img.mime};base64,${img.data}`;
}

/**
 * Com que chave esta mensagem roda (o backend decide, REGRAS.md 19.3):
 * - owner: a configuração do servidor (assinatura ou chaves do .env). Só mensagens do admin.
 * - apikey: a chave do próprio usuário (apiKey; no compat, também baseUrl).
 * - server-apikey: as CHAVES DE API do servidor, emprestadas pelo admin. Nunca a assinatura (CLAUDE_CODE_OAUTH_TOKEN).
 */
export type Auth = "owner" | "apikey" | "server-apikey";

/** Por onde o usuário está falando: o painel web ou o grupo do agente no WhatsApp. */
export type Channel = "web" | "whatsapp";

/** Esforço do app (o backend já conferiu que o modelo o aceita). Cada provedor converte para o parâmetro nativo. */
export type Effort = "baixo" | "medio" | "alto" | "extra" | "max";
export const EFFORTS: Effort[] = ["baixo", "medio", "alto", "extra", "max"];

/** Gemini (API compatível com OpenAI) só tem reasoning_effort low|medium|high; os demais níveis o backend nem oferece. */
export function geminiEffort(effort: Effort): "low" | "medium" | "high" {
  return effort === "baixo" ? "low" : effort === "medio" ? "medium" : "high";
}

/** Claude (Agent SDK, opção effort) e OpenAI (reasoning.effort) usam os mesmos nomes nos níveis que aceitam. */
export function nativeEffort(effort: Effort): "low" | "medium" | "high" | "xhigh" | "max" {
  return { baixo: "low", medio: "medium", alto: "high", extra: "xhigh", max: "max" }[effort] as "low" | "medium" | "high" | "xhigh" | "max";
}

export interface HistoryMessage {
  role: "user" | "assistant";
  content: string;
}

/** Ferramenta oferecida pelo backend: só nome, descrição e esquema. Quem executa é o backend. */
export interface ToolSpec {
  name: string;
  description: string;
  inputSchema: Record<string, unknown>;
}

/** Evento ao vivo de uma execução (REGRAS.md 11.5): texto que chega aos pedaços e etapas de ferramenta. */
export type StreamEvent =
  | { t: "delta"; text: string }
  | { t: "step"; id: string; label: string; state: "start" | "ok" | "erro" };

export interface ChatRequest {
  text: string;
  provider: Provider;
  channel: Channel;
  model?: string;
  /** Claude, OpenAI e Gemini, e só em modelo que aceita esforço. Ausente = padrão do modelo. */
  effort?: Effort;
  /** Sessão do Claude Agent SDK, só quando a conversa continua no Claude. */
  sessionId?: string;
  /** Histórico guardado pelo Geomis (Postgres). Usado quando não há sessão para retomar. */
  history: HistoryMessage[];
  /** Identifica esta execução no backend; sem ele nenhuma ferramenta roda. */
  runId?: string;
  tools: ToolSpec[];
  /** Imagens da mensagem atual (nunca do histórico). Vazio quando o modelo não lê imagem. */
  images: ImageInput[];
  /** Resumo do que já foi feito com ferramentas nesta conversa (registro do Geomis). */
  workState?: string;
  /** Regras extras do dono montadas pelo backend (ex.: manter a documentação do agente em dia, REGRAS.md 15.3). */
  regrasExtras?: string;
  auth: Auth;
  apiKey?: string;
  /** Só compat: endereço https da API compatível com OpenAI (OpenRouter e afins). */
  baseUrl?: string;
  /** Nome de quem mandou a mensagem (o dono deste espaço). */
  userName: string;
  /** Conversa compartilhada: cada mensagem de usuário vem como "[Nome]: texto". */
  shared: boolean;
  /** O dono ligou o diagnóstico do chat: devolver `diag` no resultado (REGRAS.md 11.4). */
  diagnostic?: boolean;
  /** Aborta a execução quando o dono clica em parar (POST /v1/cancel). */
  signal?: AbortSignal;
  /** Painel web: recebe o texto e as etapas enquanto são gerados. Sem ele, o comportamento é o de sempre (resposta única). */
  onEvent?: (e: StreamEvent) => void;
}

/** Uso de IA desta mensagem (só contagens, REGRAS.md 22): o backend registra em Métricas. costUsd só quando o provedor informa. */
export interface Usage {
  inputTokens: number;
  outputTokens: number;
  costUsd?: number;
}

export function addUsage(into: Usage, add: Partial<Usage> | undefined): void {
  if (!add) return;
  into.inputTokens += Number.isFinite(add.inputTokens) ? Math.max(0, add.inputTokens as number) : 0;
  into.outputTokens += Number.isFinite(add.outputTokens) ? Math.max(0, add.outputTokens as number) : 0;
  if (typeof add.costUsd === "number" && Number.isFinite(add.costUsd) && add.costUsd >= 0) into.costUsd = (into.costUsd ?? 0) + add.costUsd;
}

export interface ChatResult {
  reply: string;
  provider: Provider;
  model?: string;
  sessionId?: string;
  /** true quando a falha foi limite/cota/crédito: o backend pode trocar de provedor. */
  limitReached?: boolean;
  error?: boolean;
  /** Resumo seguro da mensagem, só quando `diagnostic` veio ligado. */
  diag?: ChatDiag;
  /** Tokens (e custo, se o provedor informou) gastos nesta mensagem, somando todas as rodadas. */
  usage?: Usage;
}

const LIMIT_HINTS = /(rate.?limit|usage.?limit|quota|credit|insufficient|429|529|limit reached|hit your limit|exceeded|overloaded|resource_exhausted)/i;

export function looksLikeLimit(message: string): boolean {
  return LIMIT_HINTS.test(message);
}

/** Transforma o histórico em texto, para quem não recebe mensagens estruturadas (sessão nova do Claude). */
export function historyAsTranscript(history: HistoryMessage[]): string {
  return history
    .map((m) => `${m.role === "user" ? "Usuário" : "Geomis"}: ${m.content}`)
    .join("\n\n");
}
