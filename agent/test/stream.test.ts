import test from "node:test";
import assert from "node:assert/strict";
import http from "node:http";
import type { AddressInfo } from "node:net";
import { streamChat } from "../src/stream.js";
import type { ChatResult, StreamEvent } from "../src/types.js";

async function serve(run: (onEvent: (e: StreamEvent) => void, signal: AbortSignal) => Promise<ChatResult>, heartbeat = 20) {
  let aborted = false;
  const srv = http.createServer((_req, res) => {
    const c = new AbortController();
    c.signal.addEventListener("abort", () => { aborted = true; });
    void streamChat(res, c, (onEvent) => run(onEvent, c.signal), heartbeat);
  });
  await new Promise<void>((ok) => srv.listen(0, "127.0.0.1", ok));
  return { url: `http://127.0.0.1:${(srv.address() as AddressInfo).port}`, aborted: () => aborted, close: () => srv.close() };
}

test("o texto parcial chega ao cliente antes do fim da execução, com keep-alive no meio", async (t) => {
  let release!: () => void;
  const gate = new Promise<void>((ok) => (release = ok));
  const s = await serve(async (onEvent) => {
    onEvent({ t: "delta", text: "Olá, " });
    await gate; // execução ainda rodando
    onEvent({ t: "delta", text: "mundo" });
    return { reply: "Olá, mundo", provider: "claude" };
  });
  t.after(s.close);
  const res = await fetch(s.url);
  const reader = res.body!.getReader();
  const dec = new TextDecoder();
  let seen = "";
  while (!seen.includes("Olá, ")) seen += dec.decode((await reader.read()).value);
  assert.ok(!seen.includes('"t":"result"'), "o resultado ainda não pode ter chegado");
  while ((seen.match(/"t":"ping"/g) ?? []).length < 2) seen += dec.decode((await reader.read()).value); // heartbeat
  release();
  for (let r = await reader.read(); !r.done; r = await reader.read()) seen += dec.decode(r.value);
  const lines = seen.trim().split("\n").map((l) => JSON.parse(l) as { t: string; text?: string; reply?: string });
  assert.deepEqual(lines.filter((l) => l.t === "delta").map((l) => l.text), ["Olá, ", "mundo"]);
  assert.equal(lines.at(-1)!.t, "result");
  assert.equal(lines.at(-1)!.reply, "Olá, mundo");
});

test("se o backend fecha a conexão no meio, a execução é abortada", async (t) => {
  // uma execução que só termina quando é abortada (como o provedor, que respeita o signal)
  const s = await serve((_onEvent, signal) => new Promise<ChatResult>((ok) => signal.addEventListener("abort", () => ok({ reply: "cancelado", provider: "claude", error: true }))));
  t.after(s.close);
  const ctl = new AbortController();
  const res = await fetch(s.url, { signal: ctl.signal });
  await res.body!.getReader().read();
  ctl.abort();
  for (let i = 0; i < 50 && !s.aborted(); i++) await new Promise((ok) => setTimeout(ok, 20));
  assert.equal(s.aborted(), true);
});

test("erro inesperado na execução vira resultado de erro, não conexão quebrada", async (t) => {
  const s = await serve(async () => { throw new Error("boom"); });
  t.after(s.close);
  const text = await (await fetch(s.url)).text();
  const last = JSON.parse(text.trim().split("\n").at(-1)!) as { t: string; error?: boolean };
  assert.equal(last.t, "result");
  assert.equal(last.error, true);
});
