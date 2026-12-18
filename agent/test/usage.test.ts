import test from "node:test";
import assert from "node:assert/strict";
import { collectStream, readUsage, turnFromResponse } from "../src/providers/chatTurn.js";
import { addUsage, type Usage } from "../src/types.js";

async function* chunks(...items: unknown[]) {
  for (const i of items) yield i;
}

test("stream: o uso vem no último chunk (stream_options.include_usage), que não tem choices", async () => {
  const t = await collectStream(chunks(
    { choices: [{ delta: { content: "oi" } }] },
    { choices: [], usage: { prompt_tokens: 12, completion_tokens: 3, cost: 0.0004 } },
  ));
  assert.deepEqual(t.usage, { inputTokens: 12, outputTokens: 3, costUsd: 0.0004 });
  assert.equal(t.text, "oi");
});

test("resposta sem stream: usage da resposta; sem usage, nada é inventado", () => {
  const com = turnFromResponse({ choices: [{ message: { content: "ok" }, finish_reason: "stop" }], usage: { prompt_tokens: 5, completion_tokens: 2 } });
  assert.deepEqual(com.usage, { inputTokens: 5, outputTokens: 2, costUsd: undefined });
  assert.equal(turnFromResponse({ choices: [{ message: { content: "ok" } }] }).usage, undefined);
  assert.equal(readUsage("texto"), undefined);
});

test("addUsage soma as rodadas e ignora valores inválidos", () => {
  const u: Usage = { inputTokens: 0, outputTokens: 0 };
  addUsage(u, { inputTokens: 10, outputTokens: 4, costUsd: 0.01 });
  addUsage(u, { inputTokens: 5, outputTokens: Number.NaN, costUsd: -1 });
  addUsage(u, undefined);
  assert.deepEqual(u, { inputTokens: 15, outputTokens: 4, costUsd: 0.01 });
});
