import { classifyProviderError, redact, type Classified } from "./errors.js";
import { OFFICIAL_BASE_URL, type Provider } from "./types.js";

function hostOf(baseUrl?: string): string | undefined {
  try {
    return baseUrl ? new URL(baseUrl).host : undefined;
  } catch {
    return undefined;
  }
}

export interface TestResult {
  ok: boolean;
  kind: Classified["kind"] | "ok";
  status?: number;
  message: string;
}

const TIMEOUT_MS = 15_000;

/**
 * "Testar conexão" (REGRAS.md 19.3): uma chamada mínima com a chave do usuário.
 * Anthropic, OpenAI e DeepSeek: lista de modelos (não gasta tokens). Compat: 1 token no modelo cadastrado
 * (a lista do OpenRouter é pública e não prova que a chave vale). Gemini: lista de modelos e, se passar, uma geração de
 * 1 token no modelo escolhido, para "Conectado" significar que o chat consegue gerar resposta.
 * A chave nunca volta na resposta.
 */
/** Modelo usado na geração mínima do Gemini quando o painel não informa o selecionado. */
export const GEMINI_TEST_MODEL = "gemini-2.5-flash";
/** Pausa base entre tentativas quando o Gemini responde 502/503/504 (ajustável nos testes). */
export const GEMINI_RETRY_MS = 1500;

/** Geração de 1 token no endpoint do chat. Falha se der erro HTTP, erro no corpo (mesmo com HTTP 200) ou resposta fora do formato. */
async function geminiGeneration(apiKey: string, model?: string): Promise<TestResult> {
  const usado = model ?? GEMINI_TEST_MODEL;
  const init: RequestInit = {
    method: "POST",
    redirect: "error",
    signal: AbortSignal.timeout(TIMEOUT_MS),
    headers: { Authorization: `Bearer ${apiKey}`, "Content-Type": "application/json" },
    body: JSON.stringify({ model: usado, messages: [{ role: "user", content: "ping" }], max_tokens: 1 }),
  };
  try {
    // 503/502/504 do Gemini ("alta demanda") costumam ser passageiros: até 3 tentativas, com pausa curta.
    let res = await fetch(`${OFFICIAL_BASE_URL.gemini}/chat/completions`, { ...init, signal: AbortSignal.timeout(TIMEOUT_MS) });
    for (let i = 0; i < 2 && [502, 503, 504].includes(res.status); i++) {
      await res.text().catch(() => "");
      await new Promise((r) => setTimeout(r, GEMINI_RETRY_MS * (i + 1)));
      res = await fetch(`${OFFICIAL_BASE_URL.gemini}/chat/completions`, { ...init, signal: AbortSignal.timeout(TIMEOUT_MS) });
    }
    const raw = (await res.text().catch(() => "")).slice(0, 4000);
    let parsed: unknown;
    try { parsed = JSON.parse(raw); } catch { /* corpo não é JSON */ }
    const first = Array.isArray(parsed) ? parsed[0] : parsed;
    const err = (first as { error?: { message?: unknown; code?: unknown } | string } | undefined)?.error;
    if (res.ok && !err && Array.isArray((first as { choices?: unknown } | undefined)?.choices)) {
      return { ok: true, kind: "ok", status: res.status, message: "Conectado" };
    }
    const texto = typeof err === "string" ? err : typeof err?.message === "string" ? err.message : raw.replace(/\s+/g, " ").slice(0, 300);
    const codigo = typeof err === "object" && typeof err?.code === "number" ? err.code : undefined;
    const status = res.ok ? codigo : res.status;
    const c = classifyProviderError("gemini", Object.assign(new Error(res.ok && !err ? `resposta sem texto gerado: ${texto}` : texto), status ? { status } : {}), { model: usado, apiKey });
    return { ok: false, kind: c.kind, status: status ?? res.status, message: `${c.message} (a lista de modelos respondeu, mas a geração no modelo ${usado} falhou${[502, 503, 504].includes(res.status) ? "; é instabilidade passageira do Google, tente de novo em instantes — a chave está válida" : ""})` };
  } catch (e) {
    const c = classifyProviderError("gemini", e, { model: usado, apiKey });
    return { ok: false, kind: c.kind, status: c.status, message: c.message };
  }
}

export async function testConnection(provider: Provider, apiKey: string, baseUrl?: string, model?: string): Promise<TestResult> {
  const name = provider === "compat" ? hostOf(baseUrl) : undefined;
  let url: string;
  const init: RequestInit = { redirect: "error", signal: AbortSignal.timeout(TIMEOUT_MS) };
  if (provider === "claude") {
    url = "https://api.anthropic.com/v1/models?limit=1";
    init.headers = { "x-api-key": apiKey, "anthropic-version": "2023-06-01" };
  } else if (provider === "openai") {
    url = "https://api.openai.com/v1/models";
    init.headers = { Authorization: `Bearer ${apiKey}` };
  } else if (provider === "compat") {
    if (!baseUrl || !model) return { ok: false, kind: "other", message: "Provedor compatível incompleto: informe endereço e modelo." };
    url = `${baseUrl}/chat/completions`;
    init.method = "POST";
    init.headers = { Authorization: `Bearer ${apiKey}`, "Content-Type": "application/json" };
    init.body = JSON.stringify({ model, messages: [{ role: "user", content: "ping" }], max_tokens: 1 });
  } else {
    url = `${OFFICIAL_BASE_URL[provider]}/models`;
    init.headers = { Authorization: `Bearer ${apiKey}` };
  }
  try {
    const res = await fetch(url, init);
    if (res.ok && provider === "gemini") return await geminiGeneration(apiKey, model);
    if (res.ok) return { ok: true, kind: "ok", status: res.status, message: "Conectado" };
    const body = redact((await res.text().catch(() => "")).slice(0, 600), apiKey);
    let texto = body;
    try {
      const j = JSON.parse(body) as { error?: { message?: unknown } | string; message?: unknown };
      const m = typeof j.error === "string" ? j.error : j.error?.message ?? j.message;
      if (typeof m === "string") texto = m;
    } catch { /* corpo não é JSON: usa o texto */ }
    const c = classifyProviderError(provider, Object.assign(new Error(texto), { status: res.status }), { model, name, apiKey });
    return { ok: false, kind: c.kind, status: res.status, message: c.message };
  } catch (e) {
    const c = classifyProviderError(provider, e, { model, name, apiKey });
    return { ok: false, kind: c.kind, status: c.status, message: c.message };
  }
}
