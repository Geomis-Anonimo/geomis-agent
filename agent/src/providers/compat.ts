import OpenAI from "openai";
import { classifyProviderError } from "../errors.js";
import { systemPrompt } from "../prompt.js";
import { executeTool, toolsConfigured } from "../tools.js";
import {
  dataUrl,
  geminiEffort,
  OFFICIAL_BASE_URL,
  type ChatCompletionsProvider,
  type ChatRequest,
  type ChatResult,
} from "../types.js";

/** Rodadas de ferramenta por mensagem (o backend também limita em 25 chamadas). */
const MAX_TOOL_ROUNDS = 8;

type Message = OpenAI.Chat.Completions.ChatCompletionMessageParam;

const NOME: Record<ChatCompletionsProvider, string> = { compat: "o provedor compatível", gemini: "o Gemini", deepseek: "o DeepSeek" };

/**
 * Gemini e DeepSeek usam este mesmo caminho: as duas têm API compatível com a da OpenAI, em endereço oficial fixo
 * (a chave do usuário só vai para ele). O endereço do usuário só existe no provedor "compat".
 *
 * Provedor compatível com a API da OpenAI (OpenRouter e afins), com a chave e o endereço do próprio usuário
 * (REGRAS.md 19.3). Usa Chat Completions, que esses provedores implementam (a Responses API, não).
 * Ferramentas do Geomis/MCP viram "function tools"; a execução é sempre do backend. Sem pesquisa na web embutida.
 * Redirecionamento é recusado: o endereço conferido pelo backend é o único que recebe a chave.
 */
export async function runCompat(req: ChatRequest & { provider: ChatCompletionsProvider }): Promise<ChatResult> {
  const provider = req.provider;
  const model = req.model;
  const baseURL = provider === "compat" ? req.baseUrl : OFFICIAL_BASE_URL[provider];
  if (!req.apiKey || !baseURL || !model) {
    return {
      reply: provider === "compat"
        ? "Provedor compatível incompleto: confira a chave, o endereço e o modelo em Configurações → Chaves de IA."
        : `Falta a chave ou o modelo ${NOME[provider]}: cadastre a chave em Configurações → Chaves de IA e escolha um modelo.`,
      provider,
      model,
      error: true,
    };
  }
  const client = new OpenAI({
    apiKey: req.apiKey,
    baseURL,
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
    req.images.length > 0
      ? {
          role: "user",
          content: [
            { type: "text", text: req.text },
            ...req.images.map((img): OpenAI.Chat.Completions.ChatCompletionContentPartImage => ({ type: "image_url", image_url: { url: dataUrl(img) } })),
          ],
        }
      : { role: "user", content: req.text },
  ];

  try {
    for (let round = 0; ; round++) {
      if (req.signal?.aborted) throw new Error("cancelado");
      const response = await client.chat.completions.create({
        model,
        messages,
        ...(tools.length > 0 ? { tools } : {}),
        // Esforço do Gemini = reasoning_effort (o raciocínio conta na saída, então o limite sobe). DeepSeek e compat: sem esforço.
        ...(provider === "gemini" && req.effort ? { reasoning_effort: geminiEffort(req.effort) } : {}),
        max_tokens: provider === "gemini" && req.effort ? 16000 : 4000,
      }, { signal: req.signal });
      const msg = response.choices[0]?.message;
      const text = (msg?.content ?? "").trim();
      const calls = (msg?.tool_calls ?? []).filter(
        (c): c is OpenAI.Chat.Completions.ChatCompletionMessageFunctionToolCall => c.type === "function",
      );
      if (calls.length === 0 || !useTools) {
        return { reply: text || "Sem resposta.", provider, model };
      }
      if (round >= MAX_TOOL_ROUNDS) {
        return {
          reply: (text ? text + "\n\n" : "") + "⚠️ Parei: muitas rodadas de ferramenta nesta mensagem.",
          provider,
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
    // Erro específico (autenticação, crédito, limite, modelo, rede ou HTTP + resumo), sem a chave (REGRAS.md 11.3)
    let host: string | undefined;
    try {
      host = provider === "compat" && baseURL ? new URL(baseURL).host : undefined;
    } catch { /* endereço já validado pelo backend */ }
    const c = classifyProviderError(provider, e, { model, name: host, apiKey: req.apiKey });
    return { reply: c.message, provider, model, limitReached: c.limit, error: true };
  }
}
