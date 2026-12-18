import { query, type Options, type SDKUserMessage } from "@anthropic-ai/claude-agent-sdk";
import { systemPrompt } from "../prompt.js";
import { allowedName, geomisToolServer, SERVER_NAME } from "../bridge/claudeTools.js";
import { toolsConfigured } from "../tools.js";
import { stepLabel } from "../steps.js";
import { classifyProviderError } from "../errors.js";
import { newDiag, newRound, safeText } from "../diag.js";
import { historyAsTranscript, looksLikeLimit, nativeEffort, type ChatRequest, type ChatResult } from "../types.js";

/**
 * Ferramentas embutidas liberadas: só pesquisa na web (sem Bash, sem escrita em disco).
 * As do Geomis/MCP chegam pelo servidor em processo "geomis" e cada uma entra em allowedTools
 * de forma explícita. Com permissionMode "dontAsk", o que não está na lista é negado.
 */
const BUILTIN_TOOLS = ["WebSearch", "WebFetch"];

/** Segredos do servidor que o Claude Code de outro usuário não precisa ver. */
const SERVER_SECRETS = ["CLAUDE_CODE_OAUTH_TOKEN", "ANTHROPIC_AUTH_TOKEN", "ANTHROPIC_API_KEY", "OPENAI_API_KEY", "GEMINI_API_KEY", "DEEPSEEK_API_KEY", "INTERNAL_TOKEN", "AGENT_TOKEN"];

/**
 * Ambiente do Claude Code desta mensagem (REGRAS.md 19.3):
 * - owner: herda o do servidor (assinatura ou ANTHROPIC_API_KEY), como sempre foi;
 * - apikey: só a chave do usuário (a assinatura do admin nunca vai junto);
 * - server-apikey: só a ANTHROPIC_API_KEY do servidor (nunca CLAUDE_CODE_OAUTH_TOKEN).
 * Devolve uma string quando não dá para rodar.
 */
export function claudeEnv(req: Pick<ChatRequest, "auth" | "apiKey">): Record<string, string | undefined> | undefined | string {
  if (req.auth === "owner") return undefined;
  const key = req.auth === "apikey" ? req.apiKey : process.env.ANTHROPIC_API_KEY;
  if (!key) return "O servidor não tem chave de API da Anthropic para emprestar. Cadastre a sua em Configurações → Chaves de IA.";
  const env: Record<string, string | undefined> = { ...process.env };
  for (const k of SERVER_SECRETS) delete env[k];
  env.ANTHROPIC_API_KEY = key;
  return env;
}

export async function runClaude(req: ChatRequest): Promise<ChatResult> {
  const env = claudeEnv(req);
  if (typeof env === "string") return { reply: env, provider: "claude", model: req.model, error: true };
  // Sem sessão para retomar (conversa nova, ou veio de outro provedor): o histórico do Geomis vira contexto
  const prompt =
    !req.sessionId && req.history.length > 0
      ? `Histórico desta conversa até agora (pode ter sido respondido por outro modelo):\n\n${historyAsTranscript(req.history)}\n\n---\nNova mensagem:\n${req.text}`
      : req.text;

  const useTools = Boolean(req.runId) && req.tools.length > 0 && toolsConfigured();
  const allowed = [...BUILTIN_TOOLS, ...(useTools ? req.tools.map((t) => allowedName(t.name)) : [])];

  const abort = new AbortController();
  req.signal?.addEventListener("abort", () => abort.abort(), { once: true });
  const options: Options = {
    abortController: abort,
    systemPrompt: systemPrompt(req),
    tools: BUILTIN_TOOLS,
    allowedTools: allowed,
    permissionMode: "dontAsk",
    settingSources: [],
    cwd: "/tmp",
    maxTurns: 20,
    // Painel ouvindo: o SDK emite o texto aos pedaços (stream_event) em vez de só a mensagem pronta
    ...(req.onEvent ? { includePartialMessages: true } : {}),
    ...(useTools ? { mcpServers: { [SERVER_NAME]: geomisToolServer(req.runId!, req.tools) } } : {}),
    ...(req.model ? { model: req.model } : {}),
    // Esforço (REGRAS.md 11.2): parâmetro nativo do Claude; o SDK ajusta sozinho se o modelo não aceitar o nível
    ...(req.effort ? { effort: nativeEffort(req.effort) } : {}),
    ...(req.sessionId ? { resume: req.sessionId } : {}),
    ...(env ? { env } : {}),
  };

  // Com imagem, o prompt vai como mensagem estruturada (texto + imagens); sem imagem, texto puro como sempre
  const input: string | AsyncIterable<SDKUserMessage> =
    req.images.length > 0
      ? (async function* () {
          yield {
            type: "user",
            parent_tool_use_id: null,
            message: {
              role: "user",
              content: [
                ...req.images.map((img) => ({ type: "image" as const, source: { type: "base64" as const, media_type: img.mime, data: img.data } })),
                { type: "text" as const, text: prompt },
              ],
            },
          } satisfies SDKUserMessage;
        })()
      : prompt;

  let reply = "";
  let sessionId: string | undefined;
  let failure: string | undefined;
  const labels = new Map<string, string>();
  // Diagnóstico: o Claude roda pelo Agent SDK (sem endereço nem HTTP nossos); registra o que o SDK emitiu
  const diag = newDiag({
    provider: "claude",
    model: req.model,
    endpoint: "Claude Agent SDK",
    stream: true,
    toolsOffered: req.tools.length,
    toolsSent: useTools ? req.tools.length : 0,
    promptChars: (typeof prompt === "string" ? prompt.length : 0) + (options.systemPrompt && typeof options.systemPrompt === "string" ? options.systemPrompt.length : 0),
  });
  const round = newRound();
  diag.rounds.push(round);
  const withDiag = (r: ChatResult): ChatResult => {
    diag.outcome = r.error ? "erro" : "ok";
    round.textChars = r.error ? 0 : r.reply.length;
    return req.diagnostic ? { ...r, diag } : r;
  };

  try {
    for await (const message of query({ prompt: input, options })) {
      if ("session_id" in message && typeof message.session_id === "string") {
        sessionId = message.session_id;
      }
      const kind = message.type === "system" || message.type === "result" ? `${message.type}:${(message as { subtype?: string }).subtype ?? ""}` : message.type;
      round.events[kind] = (round.events[kind] ?? 0) + 1;
      if (message.type === "stream_event" && req.onEvent && !message.parent_tool_use_id) {
        const ev = message.event as { type?: string; delta?: { type?: string; text?: string } };
        if (ev.type === "content_block_delta" && ev.delta?.type === "text_delta" && ev.delta.text) {
          req.onEvent({ t: "delta", text: ev.delta.text });
        }
      }
      if (message.type === "assistant" && Array.isArray(message.message?.content)) {
        for (const b of message.message.content) {
          if (b.type === "tool_use" && typeof b.name === "string") {
            round.toolCalls.push(b.name.replace(/^mcp__geomis__/, ""));
            if (typeof b.id === "string") {
              labels.set(b.id, stepLabel(b.name, b.input));
              req.onEvent?.({ t: "step", id: b.id, label: labels.get(b.id)!, state: "start" });
            }
          }
        }
      }
      if (message.type === "user" && req.onEvent && Array.isArray(message.message?.content)) {
        for (const b of message.message.content as Array<{ type?: string; tool_use_id?: string; is_error?: boolean }>) {
          if (b.type === "tool_result" && typeof b.tool_use_id === "string" && labels.has(b.tool_use_id)) {
            req.onEvent({ t: "step", id: b.tool_use_id, label: labels.get(b.tool_use_id)!, state: b.is_error ? "erro" : "ok" });
          }
        }
      }
      if (message.type === "result") {
        round.finishReason = message.subtype;
        if (message.subtype === "success" && !message.is_error) {
          reply = message.result;
        } else {
          failure =
            message.subtype === "success" ? message.result : message.errors?.join("; ") || message.subtype;
        }
      }
    }
  } catch (e) {
    failure = e instanceof Error ? e.message : String(e);
  }

  if (failure !== undefined) {
    const c = classifyProviderError("claude", failure, { model: req.model, apiKey: req.apiKey });
    const limit = c.limit || looksLikeLimit(failure);
    round.status = c.status;
    round.error = safeText(failure, req.apiKey);
    diag.error = round.error;
    return withDiag({
      reply: c.message,
      provider: "claude",
      model: req.model,
      sessionId,
      limitReached: limit,
      error: true,
    });
  }
  return withDiag({ reply: reply.trim() || "Sem resposta.", provider: "claude", model: req.model, sessionId });
}
