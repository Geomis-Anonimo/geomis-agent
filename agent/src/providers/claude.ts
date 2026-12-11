import { query, type Options } from "@anthropic-ai/claude-agent-sdk";
import { systemPrompt } from "../prompt.js";
import { allowedName, geomisToolServer, SERVER_NAME } from "../bridge/claudeTools.js";
import { toolsConfigured } from "../tools.js";
import { historyAsTranscript, looksLikeLimit, type ChatRequest, type ChatResult } from "../types.js";

/**
 * Ferramentas embutidas liberadas: só pesquisa na web (sem Bash, sem escrita em disco).
 * As do Geomis/MCP chegam pelo servidor em processo "geomis" e cada uma entra em allowedTools
 * de forma explícita. Com permissionMode "dontAsk", o que não está na lista é negado.
 */
const BUILTIN_TOOLS = ["WebSearch", "WebFetch"];

export async function runClaude(req: ChatRequest): Promise<ChatResult> {
  // Sem sessão para retomar (conversa nova, ou veio de outro provedor): o histórico do Geomis vira contexto
  const prompt =
    !req.sessionId && req.history.length > 0
      ? `Histórico desta conversa até agora (pode ter sido respondido por outro modelo):\n\n${historyAsTranscript(req.history)}\n\n---\nNova mensagem do dono:\n${req.text}`
      : req.text;

  const useTools = Boolean(req.runId) && req.tools.length > 0 && toolsConfigured();
  const allowed = [...BUILTIN_TOOLS, ...(useTools ? req.tools.map((t) => allowedName(t.name)) : [])];

  const options: Options = {
    systemPrompt: systemPrompt(req),
    tools: BUILTIN_TOOLS,
    allowedTools: allowed,
    permissionMode: "dontAsk",
    settingSources: [],
    cwd: "/tmp",
    maxTurns: 20,
    ...(useTools ? { mcpServers: { [SERVER_NAME]: geomisToolServer(req.runId!, req.tools) } } : {}),
    ...(req.model ? { model: req.model } : {}),
    ...(req.sessionId ? { resume: req.sessionId } : {}),
  };

  let reply = "";
  let sessionId: string | undefined;
  let failure: string | undefined;

  try {
    for await (const message of query({ prompt, options })) {
      if ("session_id" in message && typeof message.session_id === "string") {
        sessionId = message.session_id;
      }
      if (message.type === "result") {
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
    const limit = looksLikeLimit(failure);
    return {
      reply: limit ? "Limite do Claude atingido." : "Não consegui concluir com o Claude.",
      provider: "claude",
      model: req.model,
      sessionId,
      limitReached: limit,
      error: true,
    };
  }
  return { reply: reply.trim() || "Sem resposta.", provider: "claude", model: req.model, sessionId };
}
