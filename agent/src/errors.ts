import type { Provider } from "./types.js";

/**
 * Erros claros dos provedores de IA (REGRAS.md 10.8 e 11.3). O texto vai para o chat e para o "Testar conexão".
 * A chave NUNCA entra na mensagem: o resumo do erro passa por `redact` antes de sair.
 */
export type ErrorKind = "auth" | "credit" | "rate" | "overloaded" | "model" | "network" | "other";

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

const SDK_AUTH = ["authentication_failed", "oauth_org_not_allowed", "account_on_hold", "verification_required", "cloud_credential_error"];
const CODE_LABEL = /\b(RESOURCE_EXHAUSTED|UNAVAILABLE|rate_limit_error|rate_limit_exceeded|insufficient_quota|overloaded_error|billing_error|tokens_exceeded)\b/;
const SUBSCRIPTION = /(hit your (usage )?limit|usage limit|limit reached|out of extra usage|you'?ve reached)/i;

/** Data/hora de reset no fuso do dono (REGRAS.md 11.1.1): "17:00" se for hoje, "19/12 às 17:00" se for outro dia. */
export function formatReset(resetMs: number, now = Date.now(), tz = process.env.OWNER_TIMEZONE || "America/Sao_Paulo"): string {
  const opts = (o: Intl.DateTimeFormatOptions) => new Intl.DateTimeFormat("pt-BR", { timeZone: tz, ...o });
  const hour = opts({ hour: "2-digit", minute: "2-digit", hourCycle: "h23" }).format(resetMs);
  const day = (t: number) => opts({ day: "2-digit", month: "2-digit", year: "numeric" }).format(t);
  return day(resetMs) === day(now) ? `às ${hour}` : `em ${opts({ day: "2-digit", month: "2-digit" }).format(resetMs)} às ${hour}`;
}

/** Epoch (segundos ou milissegundos) → milissegundos. */
function toMs(n: number): number {
  return n < 1e11 ? n * 1000 : n;
}

/** "Tente de novo em 34 s" a partir do que o provedor mandou (retryDelay, Retry-After, "try again in 1.2s"). */
function retrySeconds(detail: string, headers: unknown): number | undefined {
  const h = headers as { get?: (k: string) => string | null } & Record<string, unknown> | null | undefined;
  const hv = typeof h?.get === "function" ? h.get("retry-after") : (h?.["retry-after"] as string | undefined);
  if (hv && /^\d+(\.\d+)?$/.test(String(hv))) return Number(hv);
  const m = /(?:retry[_ -]?(?:after|delay|in)|try again in|retry in)["':= ]{0,6}(\d+(?:\.\d+)?)\s*(ms|s|m|min|h)?/i.exec(detail);
  if (!m) return undefined;
  const v = Number(m[1]);
  const u = (m[2] ?? "s").toLowerCase();
  return u === "ms" ? v / 1000 : u === "m" || u === "min" ? v * 60 : u === "h" ? v * 3600 : v;
}

function humanWait(sec: number): string {
  if (sec < 60) return `${Math.max(1, Math.ceil(sec))} s`;
  if (sec < 3600) return `${Math.ceil(sec / 60)} min`;
  return `${Math.ceil(sec / 3600)} h`;
}

/** Cota por minuto × por dia, e de tokens × requisições, lidas do corpo do erro (Gemini: quotaId; OpenAI: "tokens per min (TPM)"). */
function quotaScope(detail: string): { scope?: "diária" | "por minuto"; unit: "tokens" | "requisições" } {
  const scope = /PerDay|per[ -]?day|daily|\bRPD\b|\bTPD\b/i.test(detail) ? "diária"
    : /PerMinute|per[ -]?min|\bRPM\b|\bTPM\b/i.test(detail) ? "por minuto" : undefined;
  return { scope, unit: /token|\bTPM\b|\bTPD\b/i.test(detail) ? "tokens" : "requisições" };
}

/**
 * Classifica o erro e monta a mensagem em português (sem o "⚠️": o backend põe).
 * Casos de limite (REGRAS.md 11.3): 429 com cota diária × por minuto, limite de uso da assinatura do Claude (com reset e % usado),
 * sobrecarga (529/503), crédito esgotado (insufficient_quota) e erro que veio dentro do stream.
 * @param provider quem falhou
 * @param e erro (do SDK, de fetch ou texto)
 * @param opts model: id do modelo (para "Modelo Y não disponível"); name: nome do provedor na tela; apiKey: tirada do texto;
 *   sdkError: tipo do erro do Agent SDK do Claude; resetAt: epoch do reset; used: uso (0–1 ou 0–100); now: relógio (testes)
 */
export function classifyProviderError(
  provider: Provider,
  e: unknown,
  opts: { model?: string; name?: string; apiKey?: string; body?: string; sdkError?: string; resetAt?: number; used?: number; now?: number } = {},
): Classified {
  const raw = e instanceof Error ? e.message : typeof e === "string" ? e : "";
  const detail = `${raw} ${opts.body ?? ""}`;
  const x = opts.name ?? PROVIDER_NAME[provider];
  const sdk = opts.sdkError;
  let status = statusOf(e, detail);
  if (status === undefined && sdk === "rate_limit") status = 429;
  if (status === undefined && sdk === "overloaded") status = 529;
  const name = (e as { name?: string } | null)?.name ?? "";
  const code = String((e as { code?: unknown; cause?: { code?: unknown } } | null)?.code ?? (e as { cause?: { code?: unknown } } | null)?.cause?.code ?? "");
  const now = opts.now ?? Date.now();

  const done = (kind: ErrorKind, message: string, limit = false): Classified => ({ kind, status, message, limit });
  const label = CODE_LABEL.exec(detail)?.[1];
  const tag = status !== undefined || label ? ` (${[status, label].filter((v) => v !== undefined).join(" ")})` : "";

  // Limite de uso da assinatura do Claude: "Claude AI usage limit reached|1760000000" ou "You've hit your limit · resets 5pm (fuso)"
  const epoch = /limit reached\s*\|\s*(\d{9,13})/i.exec(detail)?.[1];
  const resetText = /\bresets?\s+(?:at\s+)?([^.·\n|]{2,40}?(?:\([^)]*\))?)\s*(?:$|[.·\n|])/i.exec(detail)?.[1]?.trim();
  const resetAt = opts.resetAt ?? (epoch ? Number(epoch) : undefined);
  const pct = opts.used === undefined ? undefined : Math.round(opts.used <= 1 ? opts.used * 100 : opts.used);
  const subscription = provider === "claude" && (SUBSCRIPTION.test(detail) || (sdk === "rate_limit" && (resetAt !== undefined || pct !== undefined)));
  const reset = resetAt !== undefined ? `Libera ${formatReset(toMs(resetAt), now)}` : resetText ? `Libera ${resetText}` : undefined;
  const retry = retrySeconds(detail, (e as { headers?: unknown } | null)?.headers);
  const when = reset ?? (retry !== undefined ? `Tente de novo em ${humanWait(retry)}` : undefined);
  const withWhen = (base: string) => `${base}${when ? `. ${when}` : ""}`;

  // O Gemini responde 400 "API key not valid" para chave errada
  if (status === 401 || status === 403 || SDK_AUTH.includes(sdk ?? "") || (status === 400 && AUTH.test(detail))) {
    return done("auth", `Erro na autenticação da API key do provedor ${x}`);
  }
  if (subscription) {
    return done("rate", withWhen(`Limite de uso atingido no provedor ${x}${pct !== undefined ? ` (${pct}% usado)` : ""}`), true);
  }
  // Sem crédito de verdade (OpenAI/DeepSeek: insufficient_quota). No Gemini, "quota exceeded ... billing" é cota, não saldo.
  const noCredit = /insufficient[_ ](quota|funds|credit|balance)|credit balance|out of (funds|credits)/i.test(detail)
    || (provider !== "gemini" && provider !== "claude" && /exceeded your current quota/i.test(detail));
  if (status === 402 || sdk === "billing_error" || (noCredit && status !== 404)) {
    return done("credit", `Saldo ou crédito insuficiente no provedor ${x}${tag}`, true);
  }
  const isRate = status === 429 || /resource_exhausted|rate.?limit|usage.?limit|limit reached|hit your limit|quota/i.test(detail) && status === undefined;
  if (isRate) {
    const q = quotaScope(detail);
    const base = q.scope
      ? `Cota ${q.scope} de ${q.unit} esgotada no provedor ${x}`
      : `Limite de requisições atingido no provedor ${x}`;
    return done("rate", withWhen(base + tag), true);
  }
  if (status === 529 || ((status === 503 || status === undefined) && /overloaded|UNAVAILABLE/i.test(detail)) || sdk === "overloaded") {
    return done("overloaded", `O provedor ${x} está sobrecarregado${tag}. Tente de novo em instantes`, true);
  }
  if (status === 404 || sdk === "model_not_found" || ((status === 400 || status === undefined) && MODEL.test(detail))) {
    return done("model", `Modelo ${opts.model ?? "informado"} não disponível no provedor ${x}`);
  }
  if (CREDIT.test(detail) && status !== undefined && status < 500) {
    return done("credit", `Saldo ou crédito insuficiente no provedor ${x}${tag}`, true);
  }
  if (status === undefined && AUTH.test(detail)) return done("auth", `Erro na autenticação da API key do provedor ${x}`);
  if (status === undefined && (/Timeout|Connection/i.test(name) || NETWORK_CODES.test(code) || NETWORK_CODES.test(detail))) {
    const motivo = networkReason(e, code, name, detail);
    return done("network", `Conexão com o provedor ${x} não foi estabelecida${motivo ? ` (${motivo})` : ""}`);
  }
  if (sdk === "max_output_tokens") return done("other", `A resposta do provedor ${x} foi cortada pelo limite de tokens de saída`);
  const resumo = summary(raw || opts.body || "", opts.apiKey);
  return done("other", status !== undefined
    ? `Erro HTTP ${status} no provedor ${x}${resumo ? `: ${resumo}` : ""}`
    : `Erro no provedor ${x}${resumo ? `: ${resumo}` : " (sem detalhe)"}`);
}

/** Turno que acabou sem texto, sem ferramenta e sem erro reconhecido: aviso genérico com o motivo (nunca resposta em branco). */
export function emptyReplyMessage(provider: Provider, motivo: string, name?: string): string {
  return `O provedor ${name ?? PROVIDER_NAME[provider]} não retornou resposta (motivo: ${motivo})`;
}
