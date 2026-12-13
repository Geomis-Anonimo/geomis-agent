export type Provider = "claude" | "openai" | "compat";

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

export interface ChatRequest {
  text: string;
  provider: Provider;
  channel: Channel;
  model?: string;
  /** Só Claude e OpenAI, e só em modelo que aceita esforço. Ausente = padrão do modelo. */
  effort?: Effort;
  /** Sessão do Claude Agent SDK, só quando a conversa continua no Claude. */
  sessionId?: string;
  /** Histórico guardado pelo Geomis (Postgres). Usado quando não há sessão para retomar. */
  history: HistoryMessage[];
  /** Identifica esta execução no backend; sem ele nenhuma ferramenta roda. */
  runId?: string;
  tools: ToolSpec[];
  /** Resumo do que já foi feito com ferramentas nesta conversa (registro do Geomis). */
  workState?: string;
  auth: Auth;
  apiKey?: string;
  /** Só compat: endereço https da API compatível com OpenAI (OpenRouter e afins). */
  baseUrl?: string;
  /** Nome de quem mandou a mensagem (o dono deste espaço). */
  userName: string;
  /** Conversa compartilhada: cada mensagem de usuário vem como "[Nome]: texto". */
  shared: boolean;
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
    .map((m) => `${m.role === "user" ? "Usuário" : "Geomis"}: ${m.content}`)
    .join("\n\n");
}
