import OpenAI from "openai";
import { systemPrompt } from "../prompt.js";
import { executeTool, toolsConfigured } from "../tools.js";
import { looksLikeLimit, type ChatRequest, type ChatResult } from "../types.js";

const apiKey = process.env.OPENAI_API_KEY;
const client = apiKey ? new OpenAI({ apiKey, timeout: 120_000, maxRetries: 1 }) : null;
const DEFAULT_MODEL = process.env.OPENAI_MODEL || "";
/** Rodadas de ferramenta por mensagem (o backend também limita em 25 chamadas). */
const MAX_TOOL_ROUNDS = 8;

type InputItem = OpenAI.Responses.ResponseInputItem;

/**
 * OpenAI via Responses API. O histórico vem do Postgres do Geomis, então a conversa
 * continua mesmo que tenha começado no Claude.
 * store: false -> a OpenAI não guarda a conversa do lado dela.
 * Ferramentas do Geomis/MCP viram "function tools"; a execução é sempre do backend.
 */
export async function runOpenAI(req: ChatRequest): Promise<ChatResult> {
  const model = req.model || DEFAULT_MODEL;
  if (!client || !model) {
    return {
      reply: "OpenAI não configurada (defina OPENAI_API_KEY e OPENAI_MODEL).",
      provider: "openai",
      model,
      error: true,
    };
  }

  const useTools = Boolean(req.runId) && req.tools.length > 0 && toolsConfigured();
  const tools: OpenAI.Responses.Tool[] = [
    { type: "web_search" },
    ...(useTools
      ? req.tools.map(
          (t): OpenAI.Responses.FunctionTool => ({
            type: "function",
            name: t.name,
            description: t.description,
            parameters: t.inputSchema,
            strict: false,
          }),
        )
      : []),
  ];
  const offered = new Set(req.tools.map((t) => t.name));

  const input: InputItem[] = [
    ...req.history.map((m): InputItem => ({ role: m.role, content: m.content })),
    { role: "user", content: req.text },
  ];

  try {
    for (let round = 0; ; round++) {
      const response = await client.responses.create({
        model,
        instructions: systemPrompt(req),
        input,
        tools,
        store: false,
        max_output_tokens: 4000,
      });

      const calls = response.output.filter(
        (o): o is OpenAI.Responses.ResponseFunctionToolCall => o.type === "function_call",
      );
      if (calls.length === 0 || !useTools) {
        return { reply: response.output_text.trim() || "Sem resposta.", provider: "openai", model };
      }
      if (round >= MAX_TOOL_ROUNDS) {
        return {
          reply: (response.output_text.trim() ? response.output_text.trim() + "\n\n" : "") +
            "⚠️ Parei: muitas rodadas de ferramenta nesta mensagem.",
          provider: "openai",
          model,
        };
      }

      for (const call of calls) {
        input.push({ type: "function_call", call_id: call.call_id, name: call.name, arguments: call.arguments });
        let output: string;
        if (!offered.has(call.name)) {
          output = "Ferramenta não disponível.";
        } else {
          let args: unknown = {};
          try {
            args = call.arguments ? JSON.parse(call.arguments) : {};
          } catch {
            args = null;
          }
          output = args === null
            ? "Argumentos inválidos (JSON malformado)."
            : (await executeTool(req.runId!, call.name, args)).text;
        }
        input.push({ type: "function_call_output", call_id: call.call_id, output });
      }
    }
  } catch (e) {
    const msg = e instanceof Error ? e.message : String(e);
    const status = (e as { status?: number }).status;
    const limit = status === 429 || looksLikeLimit(msg);
    return {
      reply: limit ? "Limite da OpenAI atingido." : "Não consegui concluir com a OpenAI.",
      provider: "openai",
      model,
      limitReached: limit,
      error: true,
    };
  }
}
