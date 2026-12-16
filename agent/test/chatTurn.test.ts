import test from "node:test";
import assert from "node:assert/strict";
import { callToMessage, collectStream, emptyReason, turnFromResponse } from "../src/providers/chatTurn.js";
import { safeText } from "../src/diag.js";

async function* chunks(...items: unknown[]) {
  for (const i of items) yield i;
}

test("stream com texto e finish_reason", async () => {
  const t = await collectStream(chunks(
    { choices: [{ delta: { content: "ok" } }] },
    { choices: [{ delta: {}, finish_reason: "stop" }] },
  ));
  assert.equal(t.text, "ok");
  assert.equal(t.finishReason, "stop");
  assert.equal(t.events.chunk, 2);
});

test("stream: duas chamadas com o mesmo índice e a thought_signature da primeira", async () => {
  const sig = { google: { thought_signature: "ASSINATURA" } };
  const t = await collectStream(chunks(
    { choices: [{ delta: { tool_calls: [{ index: 0, id: "a", type: "function", function: { name: "listar", arguments: "{}" }, extra_content: sig }] } }] },
    { choices: [{ delta: { tool_calls: [{ index: 0, id: "b", type: "function", function: { name: "outra", arguments: "{\"x\":1}" } }] }, finish_reason: "tool_calls" }] },
  ));
  assert.equal(t.calls.length, 2);
  assert.deepEqual(t.calls.map((c) => c.name), ["listar", "outra"]);
  assert.deepEqual(callToMessage(t.calls[0]!), { id: "a", type: "function", function: { name: "listar", arguments: "{}" }, extra_content: sig });
  assert.equal("extra_content" in callToMessage(t.calls[1]!), false);
});

test("stream: argumentos em pedaços de uma mesma chamada são juntados", async () => {
  const t = await collectStream(chunks(
    { choices: [{ delta: { tool_calls: [{ index: 0, id: "a", function: { name: "f", arguments: "{\"a\"" } }] } }] },
    { choices: [{ delta: { tool_calls: [{ index: 0, function: { arguments: ":1}" } }] } }] },
  ));
  assert.equal(t.calls.length, 1);
  assert.equal(t.calls[0]!.arguments, "{\"a\":1}");
});

test("a assinatura volta na ida e volta da resposta completa", () => {
  const sig = { google: { thought_signature: "XYZ" } };
  const t = turnFromResponse({ choices: [{ message: { content: null, tool_calls: [{ id: "c1", type: "function", function: { name: "f", arguments: "{}" }, extra_content: sig }] }, finish_reason: "tool_calls" }] });
  assert.equal(t.calls[0]!.extra?.extra_content, sig);
  assert.equal((callToMessage(t.calls[0]!) as unknown as { extra_content: unknown }).extra_content, sig);
});

test("stream vazio e sem finish_reason explica o motivo", async () => {
  const t = await collectStream(chunks());
  assert.equal(t.text, "");
  assert.equal(t.finishReason, null);
  assert.match(emptyReason(t, false), /sem texto e sem finish_reason/);
  assert.match(emptyReason({ ...t, finishReason: "length" }, true), /finish_reason=length.*depois de usar ferramentas/);
});

test("erro dentro do stream (HTTP 200) aparece em streamError", async () => {
  const t = await collectStream(chunks({ choices: [{ delta: { content: "a" } }] }, { error: { code: 429, message: "quota" } }));
  assert.deepEqual(t.streamError, { code: 429, message: "quota" });
  assert.equal(turnFromResponse({ error: { message: "x" } }).streamError !== undefined, true);
});

test("safeText tira chave, Bearer e <secret_n>", () => {
  const out = safeText("falhou com Bearer abc123def456 e AIzaSyA1234567890123456789 <secret_3> chave-1234567890", "chave-1234567890");
  assert.ok(!/abc123def456|AIzaSy|secret_3|chave-1234567890/.test(out), out);
});
