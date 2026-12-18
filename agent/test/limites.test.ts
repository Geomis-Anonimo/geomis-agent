import test from "node:test";
import assert from "node:assert/strict";
import http from "node:http";
import type { AddressInfo } from "node:net";
import { classifyProviderError, formatReset } from "../src/errors.js";

process.env.AGENT_TOKEN = "t".repeat(40);
process.env.OWNER_TIMEZONE = "America/Sao_Paulo";

// 18/12/2026 12:00 em São Paulo (UTC-3)
const NOW = Date.UTC(2026, 11, 18, 15, 0, 0);
const hoje17h = Date.UTC(2026, 11, 18, 20, 0, 0) / 1000;

test("Claude: limite de uso da assinatura com epoch no texto mostra o horário de reset", () => {
  const c = classifyProviderError("claude", `Claude AI usage limit reached|${hoje17h}`, { now: NOW });
  assert.equal(c.kind, "rate");
  assert.equal(c.limit, true);
  assert.match(c.message, /^Limite de uso atingido no provedor Anthropic \(Claude\)\. Libera às 17:00$/);
});

test("Claude: rate_limit_event rejeitado traz reset e percentual usado", () => {
  const c = classifyProviderError("claude", "You've hit your limit", { sdkError: "rate_limit", resetAt: hoje17h, used: 1, now: NOW });
  assert.match(c.message, /Limite de uso atingido .*\(100% usado\)\. Libera às 17:00/);
});

test("Claude: horário em texto (resets 5pm) é repetido", () => {
  const c = classifyProviderError("claude", "You've hit your limit · resets 5pm (America/Sao_Paulo)", { now: NOW });
  assert.match(c.message, /Limite de uso atingido.*Libera 5pm \(America\/Sao_Paulo\)/);
});

test("Claude: reset em outro dia mostra a data", () => {
  assert.equal(formatReset(Date.UTC(2026, 11, 19, 20, 0, 0), NOW), "em 19/12 às 17:00");
});

test("Claude/Anthropic: rate_limit_error 429 da API usa Retry-After", () => {
  const e = Object.assign(new Error('429 {"type":"error","error":{"type":"rate_limit_error","message":"This request would exceed your rate limit"}}'), { status: 429, headers: { "retry-after": "42" } });
  const c = classifyProviderError("claude", e);
  assert.equal(c.limit, true);
  assert.match(c.message, /Limite de requisições atingido no provedor Anthropic \(Claude\) \(429 rate_limit_error\)\. Tente de novo em 42 s/);
});

test("Claude: overloaded 529 e erro no meio do stream (depois do HTTP 200)", () => {
  const a = classifyProviderError("claude", Object.assign(new Error("529 overloaded_error"), { status: 529 }));
  assert.equal(a.kind, "overloaded");
  assert.match(a.message, /sobrecarregado \(529 overloaded_error\)/);
  const b = classifyProviderError("claude", "overloaded_error: Overloaded", { sdkError: "overloaded" });
  assert.equal(b.kind, "overloaded");
  assert.equal(b.limit, true);
});

test("Gemini: 429 RESOURCE_EXHAUSTED por minuto × diária", () => {
  const body = (quota: string, extra = "") => `429 [{"error":{"code":429,"message":"You exceeded your current quota, please check your plan and billing details.","status":"RESOURCE_EXHAUSTED","details":[{"violations":[{"quotaId":"${quota}"}]}${extra}]}}]`;
  const min = classifyProviderError("gemini", Object.assign(new Error(body("GenerateContentInputTokensPerMinutePerProjectPerModel", ',{"retryDelay":"34s"}')), { status: 429 }));
  assert.equal(min.kind, "rate");
  assert.match(min.message, /Cota por minuto de tokens esgotada no provedor Google \(Gemini\) \(429 RESOURCE_EXHAUSTED\)\. Tente de novo em 34 s/);
  const dia = classifyProviderError("gemini", Object.assign(new Error(body("GenerateRequestsPerDayPerProjectPerModel-FreeTier")), { status: 429 }));
  assert.match(dia.message, /Cota diária de requisições esgotada no provedor Google \(Gemini\) \(429 RESOURCE_EXHAUSTED\)/);
  assert.equal(dia.limit, true);
});

test("OpenAI/DeepSeek: 429 de ritmo × insufficient_quota", () => {
  const rate = classifyProviderError("openai", Object.assign(new Error("429 Rate limit reached for gpt on tokens per min (TPM): Limit 30000. Please try again in 1.2s."), { status: 429 }));
  assert.match(rate.message, /Cota por minuto de tokens esgotada no provedor OpenAI \(429\)\. Tente de novo em 2 s/);
  const q = classifyProviderError("openai", Object.assign(new Error("429 You exceeded your current quota, please check your plan and billing details. insufficient_quota"), { status: 429 }));
  assert.equal(q.kind, "credit");
  assert.match(q.message, /Saldo ou crédito insuficiente no provedor OpenAI \(429 insufficient_quota\)/);
  const d = classifyProviderError("deepseek", Object.assign(new Error("402 Insufficient Balance"), { status: 402 }));
  assert.equal(d.kind, "credit");
});

test("a mensagem nunca leva a chave", () => {
  const key = "AIzaSyFAKEFAKEFAKEFAKEFAKEFAKE12345";
  const c = classifyProviderError("gemini", Object.assign(new Error(`500 falhou com ${key}`), { status: 500 }), { apiKey: key });
  assert.ok(!c.message.includes(key));
});

// ---- Fluxo completo (Gemini/compat com servidor local; erro no meio do stream; resposta vazia) ----

async function fake(handler: () => { status?: number; sse?: string[]; json?: unknown }) {
  const srv = http.createServer((req, res) => {
    req.resume();
    req.on("end", () => {
      const r = handler();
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
  return { url: `http://127.0.0.1:${(srv.address() as AddressInfo).port}`, close: () => srv.close() };
}

async function runGemini(url: string, provider: "gemini" | "deepseek" = "gemini") {
  process.env.BACKEND_URL = url;
  const { default: OpenAI } = await import("openai");
  const { runChatCompletions } = await import("../src/providers/compat.js");
  const client = new OpenAI({ apiKey: "AIzaFAKEKEYFAKEKEYFAKEKEY1234", baseURL: url, maxRetries: 0 });
  return runChatCompletions({
    text: "oi", provider, channel: "web", model: "m", history: [], tools: [], images: [], auth: "apikey",
    apiKey: "AIzaFAKEKEYFAKEKEYFAKEKEY1234", userName: "Dono", shared: false, diagnostic: true,
  }, client, url);
}

test("Gemini: HTTP 429 RESOURCE_EXHAUSTED diária vira aviso e entra no diagnóstico sem a chave", async (t) => {
  const f = await fake(() => ({ status: 429, json: [{ error: { code: 429, message: "Quota exceeded", status: "RESOURCE_EXHAUSTED", details: [{ violations: [{ quotaId: "GenerateRequestsPerDayPerProjectPerModel-FreeTier" }] }] } }] }));
  t.after(f.close);
  const r = await runGemini(f.url);
  assert.equal(r.error, true);
  assert.equal(r.limitReached, true);
  assert.match(r.reply, /Cota diária de requisições esgotada no provedor Google \(Gemini\) \(429 RESOURCE_EXHAUSTED\)/);
  assert.match(r.diag!.error!, /^rate: /);
  assert.ok(!JSON.stringify(r.diag).includes("AIzaFAKEKEY"));
});

test("erro no meio do stream, depois de texto e HTTP 200, vira aviso com o motivo", async (t) => {
  const f = await fake(() => ({ sse: [
    JSON.stringify({ choices: [{ delta: { content: "Começando a respos" } }] }),
    JSON.stringify({ error: { code: 429, message: "Quota exceeded for metric", status: "RESOURCE_EXHAUSTED" } }),
  ] }));
  t.after(f.close);
  const r = await runGemini(f.url);
  assert.equal(r.error, true);
  assert.equal(r.limitReached, true);
  assert.match(r.reply, /Limite de requisições atingido no provedor Google \(Gemini\) \(429 RESOURCE_EXHAUSTED\)/);
});

test("erro insufficient_quota dentro do stream (estilo OpenAI/DeepSeek) vira crédito esgotado", async (t) => {
  const f = await fake(() => ({ json: { error: { message: "You exceeded your current quota", type: "insufficient_quota", code: "insufficient_quota" } } }));
  t.after(f.close);
  const r = await runGemini(f.url, "deepseek");
  assert.equal(r.error, true);
  assert.match(r.reply, /Saldo ou crédito insuficiente no provedor DeepSeek/);
});

test("resposta sem texto e sem erro vira aviso genérico com o finish_reason", async (t) => {
  const f = await fake(() => ({ sse: [JSON.stringify({ choices: [{ delta: {}, finish_reason: "content_filter" }] }), "[DONE]"] }));
  t.after(f.close);
  const r = await runGemini(f.url);
  assert.equal(r.error, true);
  assert.match(r.reply, /não retornou resposta \(motivo: .*content_filter/);
});
