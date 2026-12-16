import { redact } from "./errors.js";
import type { Provider } from "./types.js";

/**
 * Diagnóstico do chat (REGRAS.md 11.4): um resumo por mensagem, devolvido ao backend só quando o dono ligou o modo.
 * Nunca leva a chave, os segredos (<secret_n>) nem o conteúdo das mensagens: só contagens, nomes de ferramenta e o
 * corpo do erro resumido (sempre por `safeText`).
 */
export interface DiagRound {
  /** Status HTTP da resposta do provedor (ausente quando nem chegou resposta). */
  status?: number;
  /** Tipos de evento do stream e quantos de cada (ex.: {"chunk": 12}); vazio quando não houve stream. */
  events: Record<string, number>;
  finishReason?: string | null;
  /** Nomes das ferramentas que o modelo pediu nesta rodada. */
  toolCalls: string[];
  /** Caracteres de texto recebidos. */
  textChars: number;
  error?: string;
}

export interface ChatDiag {
  provider: Provider;
  model?: string;
  /** Endereço sem a chave (host + caminho). */
  endpoint?: string;
  stream: boolean;
  toolsOffered: number;
  toolsSent: number;
  promptChars: number;
  rounds: DiagRound[];
  /** ok | vazio | erro */
  outcome?: "ok" | "vazio" | "erro";
  error?: string;
}

export function newDiag(init: Pick<ChatDiag, "provider" | "model" | "endpoint" | "stream" | "toolsOffered" | "toolsSent" | "promptChars">): ChatDiag {
  return { ...init, rounds: [] };
}

export function newRound(): DiagRound {
  return { events: {}, toolCalls: [], textChars: 0 };
}

/** Texto curto e seguro para guardar: chave, Bearer, tokens longos e <secret_n> mascarados; uma linha; até `max` caracteres. */
export function safeText(text: string, apiKey?: string, max = 400): string {
  const flat = redact(text.replace(/\s+/g, " ").trim(), apiKey).replace(/<secret_\d+>/gi, "[segredo]");
  return flat.length > max ? flat.slice(0, max) + "…" : flat;
}

/** Endereço do provedor sem credenciais nem query (a chave pode vir como ?key=). */
export function endpointOf(baseUrl: string | undefined, path: string): string | undefined {
  if (!baseUrl) return undefined;
  try {
    const u = new URL(baseUrl);
    return `${u.host}${u.pathname.replace(/\/+$/, "")}${path}`;
  } catch {
    return undefined;
  }
}
