import type { Provider } from "./types.js";

/**
 * Erros claros dos provedores de IA (REGRAS.md 10.8 e 11.3). O texto vai para o chat e para o "Testar conexão".
 * A chave NUNCA entra na mensagem: o resumo do erro passa por `redact` antes de sair.
 */
export type ErrorKind = "auth" | "credit" | "rate" | "model" | "network" | "other";

export interface Classified {
  kind: ErrorKind;
  status?: number;
  message: string;
  /** Limite/cota/crédito: o backend pode trocar de provedor (admin com modelo reserva). */
  limit: boolean;
}

export const PROVIDER_NAME: Record<Provider, string> = {
  claude: "Anthropic (Claude)",
  openai: "OpenAI",
  gemini: "Google (Gemini)",
  deepseek: "DeepSeek",
  compat: "compatível (OpenRouter e afins)",
};

/** Tira chaves e tokens do texto (a chave exata, formatos conhecidos e cabeçalhos Bearer). */
export function redact(text: string, apiKey?: string): string {
  let out = text;
  if (apiKey && apiKey.length >= 8) out = out.split(apiKey).join("[chave]");
  return out
    .replace(/Bearer\s+[A-Za-z0-9._~+/=-]+/gi, "Bearer [chave]")
    .replace(/\b(sk-[A-Za-z0-9_-]{8,}|AIza[0-9A-Za-z_-]{16,}|[A-Za-z0-9_-]{32,})\b/g, "[chave]");
}

function summary(message: string, apiKey?: string): string {
  return redact(message.replace(/\s+/g, " ").trim(), apiKey).slice(0, 200);
}

const NETWORK_CODES = /(ECONNREFUSED|ENOTFOUND|ETIMEDOUT|ECONNRESET|EAI_AGAIN|EHOSTUNREACH|ENETUNREACH|UND_ERR_[A-Z_]+|fetch failed|connection error|timed? ?out|timeout|socket hang up|network)/i;
const CREDIT = /(insufficient[_ ](quota|funds|credit|balance)|credit|balance|billing|payment|saldo|out of (funds|credits))/i;
const AUTH = /(unauthori[sz]ed|authenticat|invalid[ _-]?(x-)?api[ _-]?key|api key (not valid|invalid)|incorrect api key|permission denied|forbidden|invalid[_ ]token|login)/i;
const MODEL = /(model[^.]{0,60}(not found|does not exist|not supported|unavailable|not available|decommission|deprecated|invalid)|(not found|does not exist|unknown|invalid)[^.]{0,30}model|no such model)/i;

/** Motivo curto e seguro de uma falha de rede, para o dono saber se é DNS, bloqueio de saída, tempo ou redirecionamento. */
function networkReason(e: unknown, code: string, name: string, detail: string): string {
  const cause = (e as { cause?: { message?: unknown } } | null)?.cause;
  const causeMsg = typeof cause?.message === "string" ? cause.message : "";
  const all = `${code} ${name} ${detail} ${causeMsg}`;
  if (/redirect/i.test(all)) return "o provedor respondeu com redirecionamento, que é recusado por segurança";
  if (/ENOTFOUND|EAI_AGAIN/i.test(all)) return "o servidor não consegue resolver o endereço do provedor (DNS)";
  if (/ECONNREFUSED|EHOSTUNREACH|ENETUNREACH/i.test(all)) return "o servidor não alcança o provedor: confira a saída de rede/firewall";
  if (/ETIMEDOUT|timed? ?out|timeout/i.test(all)) return "tempo esgotado esperando o provedor";
  if (/ECONNRESET|socket hang up|UND_ERR/i.test(all)) return "a conexão foi interrompida";
  return "";
}

/** Lê o status HTTP do erro do SDK (`status`) ou, na falta, do texto ("API Error: 401 ..."). */
function statusOf(e: unknown, text: string): number | undefined {
  const s = (e as { status?: unknown; statusCode?: unknown } | null)?.status ?? (e as { statusCode?: unknown } | null)?.statusCode;
  if (typeof s === "number" && s >= 100 && s <= 599) return s;
  const m = /\b(?:HTTP|status|error|code)[: ]+\(?([1-5]\d\d)\b/i.exec(text) ?? /\b(40[0-9]|429|5\d\d)\b/.exec(text);
  return m ? Number(m[1]) : undefined;
}

/**
 * Classifica o erro e monta a mensagem em português.
 * @param provider quem falhou
 * @param e erro (do SDK, de fetch ou texto)
 * @param opts model: id do modelo (para "Modelo Y não disponível"); name: nome do provedor na tela; apiKey: tirada do texto
 */
export function classifyProviderError(
  provider: Provider,
  e: unknown,
  opts: { model?: string; name?: string; apiKey?: string; body?: string } = {},
): Classified {
  const raw = e instanceof Error ? e.message : typeof e === "string" ? e : "";
  const detail = `${raw} ${opts.body ?? ""}`;
  const x = opts.name ?? PROVIDER_NAME[provider];
  const status = statusOf(e, detail);
  const name = (e as { name?: string } | null)?.name ?? "";
  const code = String((e as { code?: unknown; cause?: { code?: unknown } } | null)?.code ?? (e as { cause?: { code?: unknown } } | null)?.cause?.code ?? "");

  const done = (kind: ErrorKind, message: string, limit = false): Classified => ({ kind, status, message, limit });

  // O Gemini responde 400 "API key not valid" para chave errada
  if (status === 401 || status === 403 || (status === 400 && AUTH.test(detail))) return done("auth", `Erro na autenticação da API key do provedor ${x}`);
  if (status === 402 || (status !== 404 && CREDIT.test(detail) && status !== 401 && status !== 403)) {
    return done("credit", `Saldo ou crédito insuficiente no provedor ${x}`, true);
  }
  if (status === 429) return done("rate", `Limite de requisições atingido no provedor ${x}`, true);
  if (status === undefined && /rate.?limit|usage.?limit|limit reached/i.test(detail)) {
    return done("rate", `Limite de requisições atingido no provedor ${x}`, true);
  }
  if (status === 404 || ((status === 400 || status === undefined) && MODEL.test(detail))) {
    return done("model", `Modelo ${opts.model ?? "informado"} não disponível no provedor ${x}`);
  }
  if (status === undefined && AUTH.test(detail)) return done("auth", `Erro na autenticação da API key do provedor ${x}`);
  if (status === undefined && (/Timeout|Connection/i.test(name) || NETWORK_CODES.test(code) || NETWORK_CODES.test(detail))) {
    const motivo = networkReason(e, code, name, detail);
    return done("network", `Conexão com o provedor ${x} não foi estabelecida${motivo ? ` (${motivo})` : ""}`);
  }
  const resumo = summary(raw || opts.body || "", opts.apiKey);
  return done("other", status !== undefined
    ? `Erro HTTP ${status} no provedor ${x}${resumo ? `: ${resumo}` : ""}`
    : `Erro no provedor ${x}${resumo ? `: ${resumo}` : " (sem detalhe)"}`);
}
