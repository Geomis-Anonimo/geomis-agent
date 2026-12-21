import { test } from "node:test";
import assert from "node:assert/strict";
import { atrasoBackoff, executar } from "../src/transport.js";
import { loadConfig } from "../src/config.js";
import { auditFalsa } from "./helpers.js";

const TOKEN = "geo_pt_" + "b".repeat(64);
const cfg = () => loadConfig({ GEOMIS_URL: "https://geomis.exemplo.com", GEOMIS_TOKEN: TOKEN, READ_ONLY: "true" });

test("backoff cresce, tem jitter e fica em 60 s", () => {
  assert.ok(atrasoBackoff(0, () => 0) >= 500 && atrasoBackoff(0, () => 1) <= 1000);
  assert.ok(atrasoBackoff(3, () => 1) > atrasoBackoff(1, () => 1));
  assert.ok(atrasoBackoff(40, () => 1) <= 60_000);
  assert.notEqual(atrasoBackoff(4, () => 0.1), atrasoBackoff(4, () => 0.9));
});

test("Ponte cai, reconecta com backoff e volta a atender; pedidos recebem resposta", async () => {
  const { audit, eventos } = auditFalsa();
  const ctl = new AbortController();
  const dormidos: number[] = [];
  const respostas: any[] = [];
  let conectou = 0;
  let passo = 0;
  const f = (async (url: URL, init: RequestInit) => {
    assert.equal(url.host, "geomis.exemplo.com");
    assert.equal(init.redirect, "error");
    assert.equal((init.headers as any)["X-Ponte-Token"], TOKEN);
    const rota = url.pathname;
    if (rota === "/api/ponte/conectar") {
      passo++;
      if (passo === 1) throw new Error("rede caiu");
      return new Response(JSON.stringify({ politica: { namespaces: ["prod"], tipos: ["pods"] } }), { status: 200 });
    }
    if (rota === "/api/ponte/poll") {
      if (passo === 2) { passo++; return new Response(JSON.stringify({ pedidos: [{ id: "p1", verbo: "get", tipo: "pods", namespace: "prod", nome: "x" }] }), { status: 200 }); }
      if (passo === 3) { passo++; throw new Error("conexão morta"); }
      await new Promise((ok) => setTimeout(ok, 20));
      if (passo >= 5) ctl.abort();
      passo++;
      return new Response(JSON.stringify({ pedidos: [] }), { status: 200 });
    }
    if (rota === "/api/ponte/resposta") { respostas.push(JSON.parse(String(init.body))); return new Response(null, { status: 204 }); }
    return new Response("?", { status: 404 });
  }) as unknown as typeof fetch;

  await executar(cfg(), {
    fetch: f, audit, aleatorio: () => 0.5,
    dormir: async (ms) => { dormidos.push(ms); },
    tratar: async (p) => ({ id: p.id, ok: true, status: 200, dados: { oi: 1 } }),
    aoPolitica: () => {}, aoConectar: () => { conectou++; },
  }, ctl.signal);

  assert.equal(conectou, 2, "conectou, caiu e reconectou");
  assert.equal(dormidos.length, 2, "esperou antes de cada reconexão");
  assert.ok(dormidos[1] >= dormidos[0], "backoff não diminui");
  assert.equal(respostas.length, 1);
  assert.equal(respostas[0].id, "p1");
  assert.ok(eventos.some((e) => e.evento === "desconectou"));
});

test("token revogado (401): não martela o Geomis (espera longa) e registra", async () => {
  const { audit, eventos } = auditFalsa();
  const ctl = new AbortController();
  const dormidos: number[] = [];
  let chamadas = 0;
  const f = (async () => { chamadas++; return new Response("", { status: 401 }); }) as unknown as typeof fetch;
  await executar(cfg(), {
    fetch: f, audit, aleatorio: () => 0.5,
    dormir: async (ms) => { dormidos.push(ms); if (dormidos.length >= 2) ctl.abort(); },
    tratar: async (p) => ({ id: p.id, ok: false, status: 500 }), aoPolitica: () => {},
  }, ctl.signal);
  assert.equal(chamadas, 2);
  assert.ok(dormidos.every((d) => d >= 30_000));
  assert.ok(eventos.some((e) => e.evento === "token_recusado"));
});

test("só fala com o host configurado e sem seguir redirecionamento", async () => {
  const { audit } = auditFalsa();
  const ctl = new AbortController();
  const vistos: string[] = [];
  const f = (async (url: URL, init: RequestInit) => { vistos.push(url.host + ":" + init.redirect); ctl.abort(); return new Response("{}", { status: 200 }); }) as unknown as typeof fetch;
  await executar(cfg(), { fetch: f, audit, dormir: async () => {}, tratar: async (p) => ({ id: p.id, ok: true, status: 200 }), aoPolitica: () => {} }, ctl.signal);
  assert.deepEqual(vistos, ["geomis.exemplo.com:error"]);
});
