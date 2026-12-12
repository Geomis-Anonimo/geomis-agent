import OpenAI from "openai";
import { systemPrompt } from "../prompt.js";
import { executeTool, toolsConfigured } from "../tools.js";
import { looksLikeLimit, type ChatRequest, type ChatResult } from "../types.js";

/** Rodadas de ferramenta por mensagem (o backend também limita em 25 chamadas). */
const MAX_TOOL_ROUNDS = 8;

type Message = OpenAI.Chat.Completions.ChatCompletionMessageParam;

/**
 * Provedor compatível com a API da OpenAI (OpenRouter e afins), com a chave e o endereço do próprio usuário
 * (REGRAS.md 19.3). Usa Chat Completions, que esses provedores implementam (a Responses API, não).
 * Ferramentas do Geomis/MCP viram "function tools"; a execução é sempre do backend. Sem pesquisa na web embutida.
 * Redirecionamento é recusado: o endereço conferido pelo backend é o único que recebe a chave.
 */
export async function runCompat(req: ChatRequest): Promise<ChatResult> {
  const model = req.model;
  if (!req.apiKey || !req.baseUrl || !model) {
    return {
      reply: "Provedor compatível incompleto: confira a chave, o endereço e o modelo em Configurações → Chaves de IA.",
      provider: "compat",
      model,
      error: true,
    };
  }
  const client = new OpenAI({
    apiKey: req.apiKey,
    baseURL: req.baseUrl,
    timeout: 120_000,
    maxRetries: 1,
    fetch: (url, init) => fetch(url, { ...init, redirect: "error" }),
  });

  const useTools = Boolean(req.runId) && req.tools.length > 0 && toolsConfigured();
  const tools: OpenAI.Chat.Completions.ChatCompletionTool[] = useTools
    ? req.tools.map((t) => ({
        type: "function",
        function: { name: t.name, description: t.description, parameters: t.inputSchema },
      }))
    : [];
  const offered = new Set(req.tools.map((t) => t.name));

  const messages: Message[] = [
    { role: "system", content: systemPrompt(req) },
    ...req.history.map((m): Message => ({ role: m.role, content: m.content })),
    { role: "user", content: req.text },
  ];

  try {
    for (let round = 0; ; round++) {
      const response = await client.chat.completions.create({
        model,
        messages,
        ...(tools.length > 0 ? { tools } : {}),
        max_tokens: 4000,
      });
      const msg = response.choices[0]?.message;
      const text = (msg?.content ?? "").trim();
      const calls = (msg?.tool_calls ?? []).filter(
        (c): c is OpenAI.Chat.Completions.ChatCompletionMessageFunctionToolCall => c.type === "function",
      );
      if (calls.length === 0 || !useTools) {
        return { reply: text || "Sem resposta.", provider: "compat", model };
      }
      if (round >= MAX_TOOL_ROUNDS) {
        return {
          reply: (text ? text + "\n\n" : "") + "⚠️ Parei: muitas rodadas de ferramenta nesta mensagem.",
          provider: "compat",
          model,
        };
      }

      messages.push({ role: "assistant", content: msg?.content ?? null, tool_calls: calls });
      for (const call of calls) {
        let output: string;
        if (!offered.has(call.function.name)) {
          output = "Ferramenta não disponível.";
        } else {
          let args: unknown = {};
          try {
            args = call.function.arguments ? JSON.parse(call.function.arguments) : {};
          } catch {
            args = null;
          }
          output = args === null
            ? "Argumentos inválidos (JSON malformado)."
            : (await executeTool(req.runId!, call.function.name, args)).text;
        }
        messages.push({ role: "tool", tool_call_id: call.id, content: output });
      }
    }
  } catch (e) {
    const msg = e instanceof Error ? e.message : String(e);
    const status = (e as { status?: number }).status;
    const limit = status === 429 || status === 402 || looksLikeLimit(msg);
    return {
      reply: limit ? "Limite ou créditos do provedor compatível esgotados." : "Não consegui concluir com o provedor compatível.",
      provider: "compat",
      model,
      limitReached: limit,
      error: true,
    };
  }
}
