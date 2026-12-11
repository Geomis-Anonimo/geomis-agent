import type { ToolSpec } from "./types.js";

/**
 * Ponte agente -> backend. O agente NÃO fala com MCP nenhum diretamente: pede ao backend,
 * que confere a execução (runId), a permissão do dono, registra e executa (ou pede aprovação).
 * Assim URL e credencial de MCP nunca passam por aqui nem pelo modelo.
 */
const BACKEND_URL = process.env.BACKEND_URL ?? "http://backend:8080";
const AGENT_TOKEN = process.env.AGENT_TOKEN ?? "";
const CALL_TIMEOUT_MS = 90_000;

export const TOOL_NAME = /^[A-Za-z0-9_-]{1,50}$/;
const MAX_TOOLS = 300;
const MAX_DESCRIPTION = 1000;
const MAX_SCHEMA_CHARS = 20_000;

export function toolsConfigured(): boolean {
  return AGENT_TOKEN.length >= 32;
}

export interface ToolCallResult {
  text: string;
  isError: boolean;
}

export async function executeTool(runId: string, tool: string, args: unknown): Promise<ToolCallResult> {
  if (!TOOL_NAME.test(tool)) return { text: "Ferramenta inválida.", isError: true };
  const safeArgs = args && typeof args === "object" && !Array.isArray(args) ? args : {};
  try {
    const res = await fetch(`${BACKEND_URL}/internal/tools/execute`, {
      method: "POST",
      headers: { "Content-Type": "application/json", "X-Agent-Token": AGENT_TOKEN },
      body: JSON.stringify({ runId, tool, args: safeArgs }),
      signal: AbortSignal.timeout(CALL_TIMEOUT_MS),
      redirect: "error",
    });
    if (!res.ok) return { text: `Backend recusou a chamada (${res.status}).`, isError: true };
    const body = (await res.json()) as { text?: unknown; isError?: unknown };
    return {
      text: typeof body.text === "string" ? body.text : "Sem resultado.",
      isError: body.isError === true,
    };
  } catch (e) {
    const name = e instanceof Error ? e.name : "erro";
    return { text: `Não consegui executar a ferramenta (${name}).`, isError: true };
  }
}

/** Valida a lista que veio do backend: nome no formato, descrição curta, esquema objeto e pequeno. */
export function parseTools(raw: unknown): ToolSpec[] {
  if (!Array.isArray(raw)) return [];
  const out: ToolSpec[] = [];
  const seen = new Set<string>();
  for (const item of raw.slice(0, MAX_TOOLS)) {
    const t = (item ?? {}) as Record<string, unknown>;
    if (typeof t.name !== "string" || !TOOL_NAME.test(t.name) || seen.has(t.name)) continue;
    const schema = t.inputSchema;
    if (!schema || typeof schema !== "object" || Array.isArray(schema)) continue;
    if ((schema as Record<string, unknown>).type !== "object") continue;
    if (JSON.stringify(schema).length > MAX_SCHEMA_CHARS) continue;
    seen.add(t.name);
    out.push({
      name: t.name,
      description: typeof t.description === "string" ? t.description.slice(0, MAX_DESCRIPTION) : "",
      inputSchema: schema as Record<string, unknown>,
    });
  }
  return out;
}
