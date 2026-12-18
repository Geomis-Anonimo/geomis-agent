import test from "node:test";
import assert from "node:assert/strict";
import http from "node:http";
import type { AddressInfo } from "node:net";

// O módulo de ferramentas lê estas variáveis ao carregar: definir antes do import
process.env.AGENT_TOKEN = "t".repeat(40);

type Handler = (body: Record<string, unknown>, n: number) => { status?: number; sse?: string[]; json?: unknown };

async function fake(handler: Handler) {
  const bodies: Record<string, unknown>[] = [];
  const executed: string[] = [];
  const srv = http.createServer((req, res) => {
    let raw = "";
    req.on("data", (c) => (raw += c));
    req.on("end", () => {
      const body = raw ? (JSON.parse(raw) as Record<string, unknown>) : {};
      if (req.url === "/internal/tools/execute") {
        executed.push(String(body.tool));
        res.setHeader("Content-Type", "application/json");
        return res.end(JSON.stringify({ text: "3 tarefas: A, B, C", isError: false }));
      }
      bodies.push(body);
      const r = handler(body, bodies.length);
      res.statusCode = r.status ?? 200;
      if (r.sse) {
        res.setHeader("Content-Type", "text/event-stream");
        res.end(r.sse.map((d) => `data: ${d}\n\n`).join(""));
      } else {
        res.setHeader("Content-Type", "application/json");
        res.end(JSON.stringify(r.json ?? {}));
      }
    });
  });
  await new Promise<void>((ok) => srv.listen(0, "127.0.0.1", ok));
  const port = (srv.address() as AddressInfo).port;
  return { url: `http://127.0.0.1:${port}`, bodies, executed, close: () => srv.close() };
}

async function run(url: string, extra: Record<string, unknown> = {}) {
  process.env.BACKEND_URL = url; // lido por tools.ts ao carregar (primeira chamada deste arquivo)
  const { default: OpenAI } = await import("openai");
  const { runChatCompletions } = await import("../src/providers/compat.js");
  const client = new OpenAI({ apiKey: "AIzaFAKEKEYFAKEKEYFAKEKEY1234", baseURL: url, maxRetries: 0 });
  return runChatCompletions({
    text: "liste minhas tarefas", provider: "gemini", channel: "web", model: "gemini-2.5-flash", history: [], runId: "run_1234567890abcdef",
    tools: [
      { name: "listar_tarefas", description: "Lista", inputSchema: { type: "object", additionalProperties: false, properties: {} } },
      { name: "criar_tarefa", description: "Cria", inputSchema: { type: "object", properties: { titulo: { type: ["string", "null"], maxLength: 50 } } } },
    ],
    images: [], auth: "apikey", apiKey: "AIzaFAKEKEYFAKEKEYFAKEKEY1234", userName: "Dono", shared: false, diagnostic: true, ...extra,
  }, client, url);
}

const sse = (o: unknown) => JSON.stringify(o);

test("Gemini: ferramenta, assinatura devolvida e resposta depois dela", async (t) => {
  // BACKEND_URL é fixado na 1ª importação de tools.js: um único servidor para o arquivo todo
  const sig = { google: { thought_signature: "SIG123" } };
  const f = await fake((body, n) => n === 1
    ? { sse: [sse({ choices: [{ delta: { tool_calls: [{ index: 0, id: "c1", type: "function", function: { name: "listar_tarefas", arguments: "{}" }, extra_content: sig }] } }] }), sse({ choices: [{ delta: {}, finish_reason: "tool_calls" }] }), "[DONE]"] }
    : { sse: [sse({ choices: [{ delta: { content: "Você tem 3 tarefas." } }] }), sse({ choices: [{ delta: {}, finish_reason: "stop" }] }), "[DONE]"] });
  t.after(f.close);
  const r = await run(f.url);
  assert.equal(r.error, undefined);
  assert.equal(r.reply, "Você tem 3 tarefas.");
  assert.deepEqual(f.executed, ["listar_tarefas"]);
  // pedido 1: esquema limpo; ferramenta sem parâmetros sem "parameters"
  const sent = (f.bodies[0]!.tools as { function: { name: string; parameters?: unknown } }[]);
  assert.equal(sent[0]!.function.parameters, undefined);
  assert.deepEqual(sent[1]!.function.parameters, { type: "object", properties: { titulo: { type: "string" } } });
  assert.equal(f.bodies[0]!.stream, true);
  // pedido 2: a assinatura voltou na chamada do assistente
  const msgs = f.bodies[1]!.messages as { role: string; tool_calls?: { extra_content?: unknown }[]; name?: string }[];
  assert.deepEqual(msgs.find((m) => m.role === "assistant")!.tool_calls![0]!.extra_content, sig);
  assert.equal(msgs.find((m) => m.role === "tool")!.name, "listar_tarefas");
  // diagnóstico: sem a chave, com nomes e contagens
  assert.equal(r.diag!.toolsSent, 2);
  assert.deepEqual(r.diag!.rounds[0]!.toolCalls, ["listar_tarefas"]);
  assert.equal(r.diag!.rounds[0]!.status, 200);
  assert.ok(!JSON.stringify(r.diag).includes("AIzaFAKE"));
});

test("Gemini: stream vazio vira aviso com o motivo, nunca resposta em branco", async (t) => {
  const f = await fake(() => ({ sse: ["[DONE]"] }));
  t.after(f.close);
  const r = await run(f.url);
  assert.equal(r.error, true);
  assert.match(r.reply, /^O provedor Google \(Gemini\) não retornou resposta \(motivo: .*sem finish_reason/);
  assert.equal(r.diag!.outcome, "vazio");
});

test("Gemini: erro dentro do stream com HTTP 200 vira erro classificado", async (t) => {
  const f = await fake(() => ({ sse: [sse({ error: { code: 429, message: "Quota exceeded", status: "RESOURCE_EXHAUSTED" } })] }));
  t.after(f.close);
  const r = await run(f.url);
  assert.equal(r.error, true);
  assert.equal(r.limitReached, true);
  assert.match(r.reply, /Limite de requisições atingido no provedor Google \(Gemini\)/);
});

test("Gemini: chave inválida (HTTP 400) vira erro de autenticação", async (t) => {
  const f = await fake(() => ({ status: 400, json: [{ error: { code: 400, message: "API key not valid. Please pass a valid API key.", status: "INVALID_ARGUMENT" } }] }));
  t.after(f.close);
  const r = await run(f.url);
  assert.equal(r.error, true);
  assert.match(r.reply, /Erro na autenticação da API key/);
  assert.equal(r.diag!.rounds[0]!.status, 400);
});

test("Gemini: chunk que não é JSON válido vira erro, não silêncio", async (t) => {
  const f = await fake(() => ({ sse: ["{isso nao e json"] }));
  t.after(f.close);
  const r = await run(f.url);
  assert.equal(r.error, true);
  assert.ok(r.reply.length > 10);
});

test("outros provedores seguem sem stream e com o esquema original", async (t) => {
  const f = await fake(() => ({ json: { choices: [{ message: { content: "oi" }, finish_reason: "stop" }] } }));
  t.after(f.close);
  const r = await run(f.url, { provider: "deepseek" });
  assert.equal(r.reply, "oi");
  assert.equal(f.bodies[0]!.stream, undefined);
  const sent = f.bodies[0]!.tools as { function: { parameters: unknown } }[];
  assert.deepEqual(sent[0]!.function.parameters, { type: "object", additionalProperties: false, properties: {} });
});

test("painel ouvindo (onEvent): DeepSeek também vai em stream; texto e etapas chegam antes do fim", async (t) => {
  const f = await fake((_body, n) => n === 1
    ? { sse: [sse({ choices: [{ delta: { content: "Vou ver. " } }] }), sse({ choices: [{ delta: { tool_calls: [{ index: 0, id: "c1", type: "function", function: { name: "listar_tarefas", arguments: "{}" } }] } }] }), sse({ choices: [{ delta: {}, finish_reason: "tool_calls" }] }), "[DONE]"] }
    : { sse: [sse({ choices: [{ delta: { content: "Você tem " } }] }), sse({ choices: [{ delta: { content: "3 tarefas." } }] }), sse({ choices: [{ delta: {}, finish_reason: "stop" }] }), "[DONE]"] });
  t.after(f.close);
  const events: unknown[] = [];
  const r = await run(f.url, { provider: "deepseek", model: "deepseek-chat", onEvent: (e: unknown) => events.push(e) });
  assert.equal(r.reply, "Você tem 3 tarefas.");
  assert.equal(f.bodies[0]!.stream, true);
  // (o estado final da etapa depende do servidor de ferramentas deste arquivo; aqui importa a ordem e que haja um fim)
  const ev = events as { t: string; text?: string; id?: string; state?: string }[];
  assert.deepEqual(ev.slice(0, 2), [{ t: "delta", text: "Vou ver. " }, { t: "step", id: "c1", label: "listar tarefas", state: "start" }]);
  assert.equal(ev[2]!.t, "step");
  assert.ok(ev[2]!.state === "ok" || ev[2]!.state === "erro");
  assert.deepEqual(ev.slice(3), [{ t: "delta", text: "Você tem " }, { t: "delta", text: "3 tarefas." }]);
});
