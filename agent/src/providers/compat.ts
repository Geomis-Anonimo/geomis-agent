import OpenAI from "openai";
import { classifyProviderError, PROVIDER_NAME } from "../errors.js";
import { endpointOf, newDiag, newRound, safeText, type ChatDiag } from "../diag.js";
import { geminiParameters, selectGeminiTools } from "../geminiSchema.js";
import { callToMessage, collectStream, emptyReason, turnFromResponse, type Turn } from "./chatTurn.js";
import { systemPrompt } from "../prompt.js";
import { trackStep } from "../steps.js";
import { executeTool, toolsConfigured } from "../tools.js";
import {
  addUsage,
  dataUrl,
  geminiEffort,
  OFFICIAL_BASE_URL,
  type ChatCompletionsProvider,
  type ChatRequest,
  type ChatResult,
  type Usage,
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
  return runChatCompletions(req, client, baseURL);
}

/** Gemini: o esquema das ferramentas é limpo e o limite de ferramentas respeitado (geminiSchema.ts); a resposta vem em stream. */
function buildTools(req: ChatRequest, provider: ChatCompletionsProvider, useTools: boolean): { tools: OpenAI.Chat.Completions.ChatCompletionTool[]; dropped: number } {
  if (!useTools) return { tools: [], dropped: 0 };
  if (provider === "gemini") {
    const sel = selectGeminiTools(req.tools);
    return {
      tools: sel.sent.map((t) => {
        const parameters = geminiParameters(t.inputSchema);
        return { type: "function", function: { name: t.name, description: t.description, ...(parameters ? { parameters } : {}) } };
      }),
      dropped: sel.dropped,
    };
  }
  return {
    tools: req.tools.map((t) => ({ type: "function", function: { name: t.name, description: t.description, parameters: t.inputSchema } })),
    dropped: 0,
  };
}

/** Status que o Gemini manda no corpo do erro (`code` numérico ou `status` em texto). */
const GRPC_STATUS: Record<string, number> = { INVALID_ARGUMENT: 400, UNAUTHENTICATED: 401, PERMISSION_DENIED: 403, NOT_FOUND: 404, RESOURCE_EXHAUSTED: 429, INTERNAL: 500, UNAVAILABLE: 503 };

/** Erro que chegou dentro do corpo/stream (HTTP 200) vira um Error com status, para o errors.ts classificar igual a um HTTP de erro. */
function bodyError(raw: unknown): Error {
  const o = (Array.isArray(raw) ? raw[0] : raw) as { message?: unknown; code?: unknown; status?: unknown; error?: unknown } | string | undefined;
  const inner = typeof o === "object" && o !== null && typeof o.error === "object" && o.error !== null ? (o.error as typeof o) : o;
  if (typeof inner === "string") return new Error(inner);
  const msg0 = typeof inner?.message === "string" ? inner.message : "erro no meio da resposta";
  // O tipo/código em texto (insufficient_quota, rate_limit_exceeded...) ajuda o classificador e o aviso
  const tag = [(inner as { type?: unknown } | undefined)?.type, inner?.code, inner?.status].find((v): v is string => typeof v === "string" && v !== "");
  const msg = tag && !msg0.includes(tag) ? `${tag}: ${msg0}` : msg0;
  const status = typeof inner?.code === "number" ? inner.code : typeof inner?.status === "string" ? GRPC_STATUS[inner.status] : undefined;
  return Object.assign(new Error(msg), status ? { status } : {});
}

/**
 * Laço do chat sobre Chat Completions, com o cliente já pronto (separado de runCompat para os testes apontarem
 * para um servidor local). Nunca devolve resposta em branco: sem texto, sem ferramenta e sem erro vira aviso com o motivo.
 */
export async function runChatCompletions(
  req: ChatRequest & { provider: ChatCompletionsProvider },
  client: OpenAI,
  baseURL: string,
): Promise<ChatResult> {
  const provider = req.provider;
  const model = req.model;
  const useTools = Boolean(req.runId) && req.tools.length > 0 && toolsConfigured();
  const { tools, dropped } = buildTools(req, provider, useTools);
  const offered = new Set(tools.map((t) => t.type === "function" ? t.function.name : ""));
  // Gemini sempre em stream; com o painel ouvindo (onEvent), todos os provedores: o texto aparece enquanto é gerado
  const stream = provider === "gemini" || Boolean(req.onEvent);

  let host: string | undefined;
  try {
    host = provider === "compat" ? new URL(baseURL).host : undefined;
  } catch { /* endereço já validado pelo backend */ }
  const nome = host ?? PROVIDER_NAME[provider];

  const system = systemPrompt(req) + (dropped > 0
    ? "\n\nObservação: por limite do provedor, só parte das ferramentas está disponível nesta conversa. Se faltar uma, diga isso ao dono."
    : "");
  const messages: Message[] = [
    { role: "system", content: system },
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

  const diag: ChatDiag = newDiag({
    provider,
    model,
    endpoint: endpointOf(baseURL, "/chat/completions"),
    stream,
    toolsOffered: req.tools.length,
    toolsSent: tools.length,
    promptChars: system.length + req.history.reduce((n, m) => n + m.content.length, 0) + req.text.length,
  });
  const usage: Usage = { inputTokens: 0, outputTokens: 0 };
  const done = (r: ChatResult, outcome: NonNullable<ChatDiag["outcome"]>, error?: string): ChatResult => {
    diag.outcome = outcome;
    if (error) diag.error = error;
    const comUso = { ...r, usage };
    return req.diagnostic ? { ...comUso, diag } : comUso;
  };

  try {
    for (let round = 0; ; round++) {
      if (req.signal?.aborted) throw new Error("cancelado");
      const r = newRound();
      diag.rounds.push(r);
      const params = {
        model: model!,
        messages,
        ...(tools.length > 0 ? { tools } : {}),
        // Esforço do Gemini = reasoning_effort. O raciocínio conta na saída: no Gemini o limite é sempre alto,
        // senão modelos que raciocinam gastam tudo pensando e a resposta vem vazia (finish_reason=length).
        ...(provider === "gemini" && req.effort ? { reasoning_effort: geminiEffort(req.effort) } : {}),
        max_tokens: provider === "gemini" ? 16000 : 4000,
        // No stream, o uso só vem se pedido (Métricas, REGRAS.md 22)
        ...(stream ? { stream_options: { include_usage: true } } : {}),
      };
      let turn: Turn;
      try {
        if (stream) {
          const { data, response } = await client.chat.completions.create({ ...params, stream: true }, { signal: req.signal }).withResponse();
          r.status = response.status;
          try {
            turn = await collectStream(data, req.onEvent ? (text) => req.onEvent!({ t: "delta", text }) : undefined);
          } catch (e) {
            if (e instanceof SyntaxError) throw new Error(`resposta do provedor com trecho inválido (${e.message})`);
            throw e;
          }
        } else {
          const { data, response } = await client.chat.completions.create(params, { signal: req.signal }).withResponse();
          r.status = response.status;
          turn = turnFromResponse(data);
        }
      } catch (e) {
        // Erro dentro do stream (HTTP 200): o SDK o lança sem status, mas o corpo traz o código
        const inBody = e instanceof Error && (e as { status?: unknown }).status === undefined && (e as { error?: unknown }).error !== undefined;
        const err = inBody ? bodyError((e as { error?: unknown }).error) : e;
        r.error = safeText(err instanceof Error ? err.message : String(err), req.apiKey);
        const st = (err as { status?: unknown } | null)?.status;
        if (typeof st === "number" && !inBody) r.status = st;
        throw err;
      }
      addUsage(usage, turn.usage);
      r.events = turn.events;
      r.finishReason = turn.finishReason;
      r.textChars = turn.text.length;
      r.toolCalls = turn.calls.map((c) => c.name);
      if (turn.streamError !== undefined) {
        const err = bodyError(turn.streamError);
        r.error = safeText(err.message, req.apiKey);
        throw err;
      }

      const text = turn.text.trim();
      turn.calls.forEach((c, i) => { if (!c.id) c.id = `call_${round}_${i}`; });
      if (turn.calls.length === 0 || !useTools) {
        if (!text) {
          const motivo = emptyReason(turn, round > 0);
          return done(
            { reply: `O provedor ${nome} não retornou resposta (motivo: ${motivo}).`, provider, model, error: true },
            "vazio",
            motivo,
          );
        }
        return done({ reply: text, provider, model }, "ok");
      }
      if (round >= MAX_TOOL_ROUNDS) {
        return done({
          reply: (text ? text + "\n\n" : "") + "⚠️ Parei: muitas rodadas de ferramenta nesta mensagem.",
          provider,
          model,
        }, "ok");
      }

      // A chamada volta como veio, com a thought_signature (extra_content) do Gemini: sem ela o turno seguinte é recusado
      messages.push({ role: "assistant", content: turn.text || null, tool_calls: turn.calls.map(callToMessage) });
      for (const call of turn.calls) {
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
          if (args === null) {
            output = "Argumentos inválidos (JSON malformado).";
          } else {
            const end = trackStep(req, call.id, call.name, args);
            const r = await executeTool(req.runId!, call.name, args);
            end(!r.isError);
            output = r.text;
          }
        }
        messages.push({
          role: "tool",
          tool_call_id: call.id,
          content: output,
          // O Gemini identifica a resposta também pelo nome da função
          ...(provider === "gemini" ? { name: call.name } : {}),
        } as Message);
      }
    }
  } catch (e) {
    // Erro específico (autenticação, crédito, limite, modelo, rede ou HTTP + resumo), sem a chave (REGRAS.md 11.3)
    const c = classifyProviderError(provider, e, { model, name: host, apiKey: req.apiKey });
    return done({ reply: c.message, provider, model, limitReached: c.limit, error: true }, "erro", safeText(`${c.kind}: ${e instanceof Error ? e.message : String(e)}`, req.apiKey));
  }
}
