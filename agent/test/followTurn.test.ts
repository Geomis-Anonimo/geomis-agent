import test from "node:test";
import assert from "node:assert/strict";
import { applyEvent, emptyTurn, parseSse, parseSteps, type TurnEvent, type TurnView } from "../../web/lib/turn.js";
import { followTurn } from "../../web/lib/follow-turn.js";

const sse = (e: TurnEvent) => `id: ${e.seq}\nevent: ${e.type}\ndata: ${JSON.stringify(e)}\n\n`;
const noSleep = async () => {};

/** Servidor falso: cada conversa tem a lista de eventos já gerados; `cutAfter` derruba o 1º stream depois de N eventos. */
function server(all: Record<string, TurnEvent[]>, opts: { cutAfter?: number; streamFails?: number; idle?: boolean } = {}) {
  const calls: string[] = [];
  let cuts = 0;
  let fails = opts.streamFails ?? 0;
  const fetchFn = (async (input: string, init?: { signal?: AbortSignal }) => {
    calls.push(input);
    const u = new URL(input, "http://x");
    const conv = u.pathname.split("/")[5]!;
    const after = Number(u.searchParams.get("after") ?? 0);
    const events = (all[conv] ?? []).filter((e) => e.seq > after);
    if (u.pathname.endsWith("/turn")) {
      const done = (all[conv] ?? []).some((e) => e.type === "done");
      return new Response(JSON.stringify({ status: done ? "done" : (all[conv] ? "running" : "idle"), events }), { status: 200 });
    }
    if (fails > 0) { fails--; return new Response("x", { status: 502 }); }
    if (opts.idle) return new Response("event: idle\ndata: {}\n\n", { status: 200 });
    const cut = opts.cutAfter !== undefined && cuts === 0 ? (cuts++, events.slice(0, opts.cutAfter)) : events;
    const body = new ReadableStream<Uint8Array>({
      start(c) {
        const enc = new TextEncoder();
        c.enqueue(enc.encode(": ok\n\n"));
        for (const e of cut) c.enqueue(enc.encode(sse(e)));
        c.close();
        init?.signal?.addEventListener("abort", () => {});
      },
    });
    return new Response(body, { status: 200, headers: { "Content-Type": "text/event-stream" } });
  }) as unknown as typeof fetch;
  return { fetchFn, calls };
}

const turn: TurnEvent[] = [
  { seq: 1, type: "delta", text: "Vou " },
  { seq: 2, type: "step", id: "t1", text: "ler documento", state: "start" },
  { seq: 3, type: "step", id: "t1", text: "ler documento", state: "ok" },
  { seq: 4, type: "delta", text: "ler. Pronto." },
  { seq: 5, type: "done", text: "Pronto.", state: "done" },
];

function collect(): { view: () => TurnView; on: (e: TurnEvent) => void } {
  let v = emptyTurn;
  return { view: () => v, on: (e) => { v = applyEvent(v, e); } };
}

test("o painel ignora evento repetido e monta texto e etapas", () => {
  let v = emptyTurn;
  for (const e of [...turn.slice(0, 3), ...turn.slice(1, 4)]) v = applyEvent(v, e); // 2 e 3 chegam duas vezes
  assert.equal(v.lastSeq, 4);
  assert.deepEqual(v.items, [
    { kind: "text", text: "Vou " },
    { kind: "step", id: "t1", label: "ler documento", state: "ok" },
    { kind: "text", text: "ler. Pronto." },
  ]);
  assert.equal(v.done, null);
});

test("parseSse junta quadros partidos e entende idle/reconnect", () => {
  const raw = sse(turn[0]!) + sse(turn[1]!);
  const a = parseSse(raw.slice(0, 50));
  assert.equal(a.events.length, 0);
  const b = parseSse(a.rest + raw.slice(50) + "event: reconnect\ndata: {}\n\n");
  assert.deepEqual(b.events.map((e) => e.seq), [1, 2]);
  assert.equal(b.reconnect, true);
  assert.equal(parseSse("event: idle\ndata: {}\n\n").idle, true);
  assert.deepEqual(parseSse(": ping\n\n").events, []);
});

test("queda de conexão no meio do turno: reconecta do último evento, sem duplicar nem pular", async () => {
  const s = server({ A: turn }, { cutAfter: 2 });
  const c = collect();
  const r = await followTurn("A", 0, c.on, new AbortController().signal, { fetchFn: s.fetchFn, sleep: noSleep });
  assert.equal(r, "done");
  assert.equal(c.view().items.filter((i) => i.kind === "text").map((i) => (i as { text: string }).text).join(""), "Vou ler. Pronto.");
  assert.equal(c.view().lastSeq, 5);
  assert.equal(c.view().done?.reply, "Pronto.");
  assert.match(s.calls[0]!, /after=0$/);
  assert.match(s.calls[1]!, /after=2$/); // continua de onde parou
});

test("reconexão depois do fim do turno mostra a resposta final", async () => {
  const s = server({ A: turn });
  const c = collect();
  assert.equal(await followTurn("A", 0, c.on, new AbortController().signal, { fetchFn: s.fetchFn, sleep: noSleep }), "done");
  assert.equal(c.view().done?.status, "done");
  assert.equal(c.view().done?.reply, "Pronto.");
});

test("sem nada rodando (turno expirou): idle, a tela recarrega as mensagens", async () => {
  const s = server({}, { idle: true });
  assert.equal(await followTurn("A", 0, () => {}, new AbortController().signal, { fetchFn: s.fetchFn, sleep: noSleep }), "idle");
});

test("SSE que não conecta: reconecta com backoff e, em último caso, faz polling até o fim", async () => {
  const s = server({ A: turn }, { streamFails: 99 });
  const sleeps: number[] = [];
  const c = collect();
  const r = await followTurn("A", 0, c.on, new AbortController().signal, { fetchFn: s.fetchFn, sleep: async (ms) => { sleeps.push(ms); } });
  assert.equal(r, "done");
  assert.deepEqual(sleeps.slice(0, 3), [1000, 2000, 4000]); // backoff
  assert.ok(s.calls.some((u) => u.includes("/turn?after=0")));
  assert.equal(c.view().lastSeq, 5);
});

test("servidor inalcançável: desiste com 'lost' em vez de ficar esperando para sempre", async () => {
  const fetchFn = (async () => { throw new TypeError("fetch failed"); }) as unknown as typeof fetch;
  assert.equal(await followTurn("A", 0, () => {}, new AbortController().signal, { fetchFn, sleep: noSleep }), "lost");
});

test("trocar de conversa durante o stream e duas conversas em paralelo não se misturam", async () => {
  const B: TurnEvent[] = [
    { seq: 1, type: "delta", text: "resposta de B" },
    { seq: 2, type: "done", text: "resposta de B", state: "done" },
  ];
  const s = server({ A: turn, B });
  const a = collect();
  const b = collect();
  const ctlA = new AbortController();
  const ctlB = new AbortController();
  // A começa; o usuário "troca de conversa" e solta o acompanhamento de A (a geração segue no servidor)
  const pa = followTurn("A", 0, a.on, ctlA.signal, { fetchFn: s.fetchFn, sleep: noSleep });
  ctlA.abort();
  await pa;
  const pb = followTurn("B", 0, b.on, ctlB.signal, { fetchFn: s.fetchFn, sleep: noSleep });
  assert.equal(await pb, "done");
  assert.equal(b.view().done?.reply, "resposta de B");
  assert.ok(!JSON.stringify(b.view()).includes("Vou"), "B não recebe nada de A");
  // volta para A: reabre do zero (after=0) e recebe tudo, uma vez só
  const a2 = collect();
  assert.equal(await followTurn("A", 0, a2.on, new AbortController().signal, { fetchFn: s.fetchFn, sleep: noSleep }), "done");
  assert.equal(a2.view().done?.reply, "Pronto.");
  assert.ok(!JSON.stringify(a2.view()).includes("resposta de B"));
});

test("etapas guardadas com a resposta voltam como linhas do 'Ver etapas'", () => {
  const items = parseSteps(JSON.stringify([{ k: "text", t: "Vou ler." }, { k: "step", t: "ler doc", id: "t1", s: "ok" }, { k: "x" }]));
  assert.deepEqual(items, [{ kind: "text", text: "Vou ler." }, { kind: "step", id: "t1", label: "ler doc", state: "ok" }]);
  assert.deepEqual(parseSteps("não é json"), []);
  assert.deepEqual(parseSteps(null), []);
});
