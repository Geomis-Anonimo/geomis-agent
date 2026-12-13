import OpenAI from "openai";
import { OFFICIAL_BASE_URL, type Auth, type Provider } from "./types.js";

export interface RawModel {
  id: string;
  name?: string;
}

/** available=false: este acesso não consegue listar (ex.: assinatura do Claude, sem chave de API). O backend usa a lista fixa. */
export interface ModelList {
  models: RawModel[];
  available: boolean;
}

const MAX_MODELS = 500;
const UNAVAILABLE: ModelList = { models: [], available: false };

/**
 * Lista os modelos que a conta enxerga no provedor (o backend filtra só chat e guarda em cache por horas).
 * Chave: a do usuário (apikey) ou a do servidor (owner / server-apikey). Nunca é registrada em log nem devolvida.
 */
export async function listModels(provider: Exclude<Provider, "compat">, auth: Auth, userKey?: string): Promise<ModelList> {
  try {
    // Gemini e DeepSeek: só com a chave do usuário (não há chave do servidor para eles)
    if (provider === "gemini" || provider === "deepseek") return await listOfficial(provider, auth === "apikey" ? userKey : undefined);
    if (provider === "openai") return await listOpenAI(auth === "apikey" ? userKey : process.env.OPENAI_API_KEY);
    return await listAnthropic(auth === "apikey" ? userKey : process.env.ANTHROPIC_API_KEY);
  } catch (e) {
    console.warn(`Lista de modelos de ${provider} indisponível:`, e instanceof Error ? e.name : "erro");
    return UNAVAILABLE;
  }
}

async function listOpenAI(key: string | undefined): Promise<ModelList> {
  if (!key) return UNAVAILABLE;
  const client = new OpenAI({ apiKey: key, timeout: 10_000, maxRetries: 0 });
  const models: RawModel[] = [];
  for await (const m of client.models.list()) {
    models.push({ id: m.id });
    if (models.length >= MAX_MODELS) break;
  }
  return { models, available: true };
}

async function listAnthropic(key: string | undefined): Promise<ModelList> {
  if (!key) return UNAVAILABLE; // só com a assinatura (CLAUDE_CODE_OAUTH_TOKEN) a API de modelos não responde
  const models: RawModel[] = [];
  let after: string | undefined;
  for (let page = 0; page < 5; page++) {
    const url = new URL("https://api.anthropic.com/v1/models");
    url.searchParams.set("limit", "100");
    if (after) url.searchParams.set("after_id", after);
    const res = await fetch(url, {
      headers: { "x-api-key": key, "anthropic-version": "2023-06-01" },
      signal: AbortSignal.timeout(10_000),
    });
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    const json = (await res.json()) as { data?: { id?: unknown; display_name?: unknown }[]; has_more?: boolean; last_id?: string };
    for (const m of json.data ?? []) {
      if (typeof m.id === "string") models.push({ id: m.id, name: typeof m.display_name === "string" ? m.display_name : undefined });
    }
    if (!json.has_more || !json.last_id || models.length >= MAX_MODELS) break;
    after = json.last_id;
  }
  return { models, available: true };
}

/** Gemini e DeepSeek: GET {endereço oficial}/models (formato da OpenAI). O Gemini devolve ids como "models/gemini-2.5-pro". */
async function listOfficial(provider: "gemini" | "deepseek", key: string | undefined): Promise<ModelList> {
  if (!key) return UNAVAILABLE;
  const res = await fetch(`${OFFICIAL_BASE_URL[provider]}/models`, {
    headers: { Authorization: `Bearer ${key}` },
    redirect: "error",
    signal: AbortSignal.timeout(10_000),
  });
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  const json = (await res.json()) as { data?: { id?: unknown }[] };
  const models: RawModel[] = [];
  for (const m of json.data ?? []) {
    if (typeof m.id === "string") models.push({ id: m.id.replace(/^models\//, "") });
    if (models.length >= MAX_MODELS) break;
  }
  return { models, available: true };
}
