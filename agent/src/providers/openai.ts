import OpenAI from "openai";
import { systemPrompt } from "../prompt.js";
import { trackStep } from "../steps.js";
import { executeTool, toolsConfigured } from "../tools.js";
import { classifyProviderError, emptyReplyMessage } from "../errors.js";
import { endpointOf, newDiag, newRound, safeText } from "../diag.js";
import { addUsage, dataUrl, nativeEffort, type ChatRequest, type ChatResult, type Usage } from "../types.js";

const apiKey = process.env.OPENAI_API_KEY;
/** Cliente com a chave do servidor (mensagens do admin, ou de quem o admin emprestou a chave). */
const serverClient = apiKey ? new OpenAI({ apiKey, timeout: 120_000, maxRetries: 1 }) : null;

/** Chave desta mensagem: a do usuário (apikey) ou a do servidor (owner / server-apikey). REGRAS.md 19.3. */
function clientFor(req: ChatRequest): OpenAI | null {
  if (req.auth === "apikey") return req.apiKey ? new OpenAI({ apiKey: req.apiKey, timeout: 120_000, maxRetries: 1 }) : null;
  return serverClient;
}
const DEFAULT_MODEL = process.env.OPENAI_MODEL || "";
/** Rodadas de ferramenta por mensagem (o backend também limita em 25 chamadas). */
const MAX_TOOL_ROUNDS = 8;

type InputItem = OpenAI.Responses.ResponseInputItem;

/** Erro que a OpenAI mandou dentro da resposta (status "failed" ou evento do stream): leva o código (rate_limit_exceeded, insufficient_quota...) para o classificador. */
function failedResponse(err: { code?: string | null; message?: string | null } | null | undefined): Error {
  const code = err?.code ?? "";
  const status = /rate_limit/.test(code) ? 429 : undefined;
  return Object.assign(new Error(`${code ? `${code}: ` : ""}${err?.message ?? "a resposta falhou"}`), status ? { status } : {});
}

/**
 * OpenAI via Responses API. O histórico vem do Postgres do Geomis, então a conversa
 * continua mesmo que tenha começado no Claude.
 * store: false -> a OpenAI não guarda a conversa do lado dela.
 * Ferramentas do Geomis/MCP viram "function tools"; a execução é sempre do backend.
 */
export async function runOpenAI(req: ChatRequest): Promise<ChatResult> {
  const model = req.model || DEFAULT_MODEL;
  const client = clientFor(req);
  if (!client || !model) {
    return {
      reply: req.auth === "owner"
        ? "OpenAI não configurada (defina OPENAI_API_KEY e OPENAI_MODEL)."
        : !client
          ? "O servidor não tem chave da OpenAI para emprestar. Cadastre a sua em Configurações → Chaves de IA."
          : "Escolha um modelo da OpenAI (ex.: /definir-modelo openai:gpt-4o-mini).",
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
    req.images.length > 0
      ? {
          role: "user",
          content: [
            { type: "input_text", text: req.text },
            ...req.images.map((img): OpenAI.Responses.ResponseInputImage => ({ type: "input_image", image_url: dataUrl(img), detail: "auto" })),
          ],
        }
      : { role: "user", content: req.text },
  ];

  const instructions = systemPrompt(req);
  const diag = newDiag({
    provider: "openai",
    model,
    endpoint: endpointOf("https://api.openai.com/v1", "/responses"),
    stream: Boolean(req.onEvent),
    toolsOffered: req.tools.length,
    toolsSent: tools.filter((t) => t.type === "function").length,
    promptChars: instructions.length + req.history.reduce((n, m) => n + m.content.length, 0) + req.text.length,
  });
  const usage: Usage = { inputTokens: 0, outputTokens: 0 };
  const fin = (r: ChatResult, error?: string): ChatResult => {
    diag.outcome = r.error ? "erro" : "ok";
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
        model,
        instructions,
        input,
        tools,
        store: false,
        // Esforço = reasoning.effort. O raciocínio conta no limite de saída, então ele sobe quando há esforço.
        ...(req.effort ? { reasoning: { effort: nativeEffort(req.effort) } } : {}),
        max_output_tokens: req.effort ? 16000 : 4000,
      };
      let response: OpenAI.Responses.Response;
      if (req.onEvent) {
        // Painel ouvindo: stream da Responses API; o texto vai ao painel conforme chega e a resposta final vem no response.completed
        let final: OpenAI.Responses.Response | undefined;
        for await (const ev of await client.responses.create({ ...params, stream: true }, { signal: req.signal })) {
          if (ev.type === "response.output_text.delta") req.onEvent({ t: "delta", text: ev.delta });
          else if (ev.type === "response.completed" || ev.type === "response.incomplete") final = ev.response;
          else if (ev.type === "response.failed") throw failedResponse(ev.response.error);
          else if (ev.type === "error") throw failedResponse({ code: ev.code ?? undefined, message: ev.message });
        }
        if (!final) throw new Error("o stream terminou sem a resposta completa");
        response = final;
      } else {
        response = await client.responses.create(params, { signal: req.signal });
      }

      // Resposta sem stream que voltou com status "failed" (HTTP 200): vira erro classificado, não resposta vazia
      if (response.status === "failed") throw failedResponse(response.error);
      addUsage(usage, { inputTokens: response.usage?.input_tokens, outputTokens: response.usage?.output_tokens });
      const calls = response.output.filter(
        (o): o is OpenAI.Responses.ResponseFunctionToolCall => o.type === "function_call",
      );
      r.status = 200;
      for (const o of response.output) r.events[o.type] = (r.events[o.type] ?? 0) + 1;
      r.finishReason = response.incomplete_details?.reason ?? response.status ?? null;
      r.toolCalls = calls.map((c) => c.name);
      r.textChars = response.output_text.length;
      if (calls.length === 0 || !useTools) {
        if (!response.output_text.trim()) {
          const motivo = `${response.incomplete_details?.reason ? `incomplete: ${response.incomplete_details.reason}` : `status=${response.status ?? "desconhecido"}`}${round > 0 ? ", depois de usar ferramentas" : ""}`;
          r.error = `vazio: ${motivo}`;
          return fin({ reply: emptyReplyMessage("openai", motivo), provider: "openai", model, error: true }, r.error);
        }
        return fin({ reply: response.output_text.trim(), provider: "openai", model });
      }
      if (round >= MAX_TOOL_ROUNDS) {
        return fin({
          reply: (response.output_text.trim() ? response.output_text.trim() + "\n\n" : "") +
            "⚠️ Parei: muitas rodadas de ferramenta nesta mensagem.",
          provider: "openai",
          model,
        });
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
          if (args === null) {
            output = "Argumentos inválidos (JSON malformado).";
          } else {
            const end = trackStep(req, call.call_id, call.name, args);
            const r = await executeTool(req.runId!, call.name, args);
            end(!r.isError);
            output = r.text;
          }
        }
        input.push({ type: "function_call_output", call_id: call.call_id, output });
      }
    }
  } catch (e) {
    const c = classifyProviderError("openai", e, { model, apiKey: req.apiKey });
    const last = diag.rounds[diag.rounds.length - 1];
    const detalhe = safeText(`${c.kind}: ${e instanceof Error ? e.message : String(e)}`, req.apiKey);
    if (last) {
      last.error = detalhe;
      const st = (e as { status?: unknown } | null)?.status;
      if (typeof st === "number") last.status = st;
    }
    return fin({ reply: c.message, provider: "openai", model, limitReached: c.limit, error: true }, detalhe);
  }
}
