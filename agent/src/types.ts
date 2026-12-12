export type Provider = "claude" | "openai";

/** Por onde o dono está falando: o painel web ou o grupo do agente no WhatsApp. */
export type Channel = "web" | "whatsapp";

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

export interface ChatRequest {
  text: string;
  provider: Provider;
  channel: Channel;
  model?: string;
  /** Sessão do Claude Agent SDK, só quando a conversa continua no Claude. */
  sessionId?: string;
  /** Histórico guardado pelo Geomis (Postgres). Usado quando não há sessão para retomar. */
  history: HistoryMessage[];
  /** Identifica esta execução no backend; sem ele nenhuma ferramenta roda. */
  runId?: string;
  tools: ToolSpec[];
  /** Resumo do que já foi feito com ferramentas nesta conversa (registro do Geomis). */
  workState?: string;
}

export interface ChatResult {
  reply: string;
  provider: Provider;
  model?: string;
  sessionId?: string;
  /** true quando a falha foi limite/cota/crédito: o backend pode trocar de provedor. */
  limitReached?: boolean;
  error?: boolean;
}

const LIMIT_HINTS = /(rate.?limit|usage.?limit|quota|credit|insufficient|429|limit reached|exceeded)/i;

export function looksLikeLimit(message: string): boolean {
  return LIMIT_HINTS.test(message);
}

/** Transforma o histórico em texto, para quem não recebe mensagens estruturadas (sessão nova do Claude). */
export function historyAsTranscript(history: HistoryMessage[]): string {
  return history
    .map((m) => `${m.role === "user" ? "Dono" : "Geomis"}: ${m.content}`)
    .join("\n\n");
}
