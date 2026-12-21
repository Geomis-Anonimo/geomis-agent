import { listarTipo } from "../src/leitura.js";
import { test } from "node:test";
import assert from "node:assert/strict";
import { criarHandler, LIMITES } from "../src/handler.js";
import type { Politica } from "../src/policy.js";
import { auditFalsa, kubeFalso } from "./helpers.js";

const pol: Politica = { namespaces: ["prod"], tipos: ["nodes", "pods", "deployments", "events", "namespaces"] };
const podJson = JSON.stringify({ metadata: { name: "p1", managedFields: [1] }, spec: { containers: [{ name: "a", env: [{ name: "API_TOKEN", value: "segredo123" }] }] } });

test("READ_ONLY: qualquer verbo que não seja get/list/watch é recusado e auditado", async () => {
  const { audit, eventos } = auditFalsa();
  const { kube, chamadas } = kubeFalso();
  const tratar = criarHandler(kube, audit, () => pol);
  for (const verbo of ["delete", "create", "patch", "update", "apply", "exec", "deletecollection"]) {
    const r = await tratar({ id: "1", verbo, tipo: "pods", namespace: "prod", nome: "p1" });
    assert.equal(r.ok, false);
    assert.equal(r.status, 403);
    assert.equal(r.motivo, "recusado");
  }
  assert.equal(chamadas.length, 0, "nada chegou ao cluster");
  assert.ok(eventos.filter((e) => e.evento === "recusado").length >= 7);
});

test("tipo fora da lista (Secrets, ConfigMaps, exec) e namespace não permitido são recusados", async () => {
  const { audit } = auditFalsa();
  const { kube, chamadas } = kubeFalso();
  const tratar = criarHandler(kube, audit, () => pol);
  for (const tipo of ["secrets", "configmaps", "services", "pods/exec", "../secrets", "serviceaccounts"]) {
    const r = await tratar({ id: "1", verbo: "get", tipo, namespace: "prod", nome: "x" });
    assert.equal(r.ok, false, tipo);
    assert.equal(r.status, 403, tipo);
  }
  for (const namespace of ["kube-system", "hml", undefined]) {
    const r = await tratar({ id: "2", verbo: "get", tipo: "pods", namespace, nome: "x" });
    assert.equal(r.status, 403, String(namespace));
  }
  const r = await tratar({ id: "3", verbo: "get", tipo: "pods", namespace: "prod", nome: "../x" });
  assert.equal(r.status, 403);
  assert.equal(chamadas.length, 0);
});

test("política com tipos reduzidos recusa os demais; namespaces vazios excluem os de sistema", async () => {
  const { audit } = auditFalsa();
  const { kube } = kubeFalso();
  const so: Politica = { namespaces: [], tipos: ["pods"] };
  const tratar = criarHandler(kube, audit, () => so);
  assert.equal((await tratar({ id: "1", verbo: "get", tipo: "deployments", namespace: "prod", nome: "x" })).status, 403);
  assert.equal((await tratar({ id: "2", verbo: "get", tipo: "pods", namespace: "kube-system", nome: "x" })).status, 403);
});

test("logs vêm com a máscara de segredos", async () => {
  const { audit, eventos } = auditFalsa();
  const { kube, chamadas } = kubeFalso({ "/api/v1/namespaces/prod/pods/p1/log": { body: "ok\ntoken=abc123segredo\nAuthorization: Bearer zzzzzzzzzzzz1\nfim" } });
  const tratar = criarHandler(kube, audit, () => pol);
  const r = await tratar({ id: "1", verbo: "get", tipo: "pods/log", namespace: "prod", nome: "p1", params: { linhas: 99999 } });
  assert.equal(r.ok, true);
  const texto = (r.dados as any).texto as string;
  assert.ok(!texto.includes("abc123segredo") && !texto.includes("zzzzzzzzzzzz1"));
  assert.ok(texto.includes("fim"));
  assert.match(chamadas[0], new RegExp(`tailLines=${LIMITES.linhasMax}&limitBytes=${LIMITES.maxBytesLog}`), "linhas limitadas");
  assert.ok(!JSON.stringify(eventos).includes("abc123segredo"), "log nunca vai para a auditoria");
});

test("detalhe do pod sai sem managedFields e com env sensível mascarado", async () => {
  const { audit } = auditFalsa();
  const { kube } = kubeFalso({ "/api/v1/namespaces/prod/pods/p1": { body: podJson } });
  const r = await criarHandler(kube, audit, () => pol)({ id: "1", verbo: "get", tipo: "pods", namespace: "prod", nome: "p1" });
  const s = JSON.stringify(r.dados);
  assert.ok(!s.includes("segredo123") && !s.includes("managedFields"));
});

test("limite de tamanho: recurso truncado vira 413", async () => {
  const { audit } = auditFalsa();
  const { kube } = kubeFalso({ "/api/v1/namespaces/prod/pods/p1": { body: "{", truncated: true } });
  const r = await criarHandler(kube, audit, () => pol)({ id: "1", verbo: "get", tipo: "pods", namespace: "prod", nome: "p1" });
  assert.equal(r.status, 413);
});

test("limite de taxa por minuto", async () => {
  const { audit } = auditFalsa();
  const { kube } = kubeFalso({ "/api/v1/namespaces/prod/pods/p1": { body: podJson } });
  let agora = 1_000_000;
  const tratar = criarHandler(kube, audit, () => pol, () => agora);
  for (let i = 0; i < LIMITES.porMinuto; i++) assert.equal((await tratar({ id: String(i + 1), verbo: "get", tipo: "pods", namespace: "prod", nome: "p1" })).ok, true);
  assert.equal((await tratar({ id: "x", verbo: "get", tipo: "pods", namespace: "prod", nome: "p1" })).status, 429);
  agora += 61_000;
  assert.equal((await tratar({ id: "y", verbo: "get", tipo: "pods", namespace: "prod", nome: "p1" })).ok, true);
});

test("com READ_ONLY o cliente do cluster só sabe fazer GET; sem ele, só ganha o PATCH (nunca POST, PUT ou DELETE)", async () => {
  const { readFileSync } = await import("node:fs");
  const fonte = readFileSync(new URL("../src/kube.ts", import.meta.url), "utf8");
  assert.ok(!/method:\s*"(POST|PUT|DELETE)"/i.test(fonte));
  assert.equal((fonte.match(/method:\s*"/g) ?? []).length, 2);
  const { clienteKube } = await import("../src/kube.js");
  const alvo = { host: "127.0.0.1", port: 1 };
  assert.equal(clienteKube(alvo).patch, undefined);
  assert.equal(clienteKube(alvo, true).patch, undefined);
  assert.equal(typeof clienteKube(alvo, false).patch, "function");
});

test("pod com vários containers: sem container informado, tenta de novo com o padrão do pod", async () => {
  const { audit } = auditFalsa();
  const chamadas: string[] = [];
  const kube = {
    async get(path: string) {
      chamadas.push(path);
      if (path.includes("/log?") && !path.includes("container=")) return { status: 400, body: "a container name must be specified", truncated: false };
      if (path.includes("/log?")) return { status: 200, body: "linha do app", truncated: false };
      return { status: 200, body: JSON.stringify({ metadata: { annotations: { "kubectl.kubernetes.io/default-container": "app" } }, spec: { containers: [{ name: "sidecar" }, { name: "app" }] } }), truncated: false };
    },
    async watch() {},
  };
  const r = await criarHandler(kube, audit, () => pol)({ id: "1", verbo: "get", tipo: "pods/log", namespace: "prod", nome: "p1" });
  assert.equal(r.ok, true);
  assert.equal((r.dados as any).texto, "linha do app");
  assert.ok(chamadas.some((c) => c.includes("container=app")));
});

test("log da execução anterior pede previous=true", async () => {
  const { audit } = auditFalsa();
  const { kube, chamadas } = kubeFalso({ "/api/v1/namespaces/prod/pods/p1/log": { body: "antes" } });
  const r = await criarHandler(kube, audit, () => pol)({ id: "1", verbo: "get", tipo: "pods/log", namespace: "prod", nome: "p1", params: { container: "app", previous: true } });
  assert.equal(r.ok, true);
  assert.match(chamadas[0], /previous=true.*container=app/);
});

test("listagem segue a paginação do cluster (todos os pods aparecem)", async () => {
  const pod = (n: string) => ({ metadata: { name: n, namespace: "prod" }, spec: { containers: [{ name: "a" }, { name: "b" }] }, status: { phase: "Running" } });
  const paginas: string[] = [];
  const kube = {
    async get(path: string) {
      paginas.push(path);
      const segunda = path.includes("continue=");
      return { status: 200, truncated: false, body: JSON.stringify({ metadata: segunda ? {} : { continue: "tok" }, items: [pod(segunda ? "p2" : "p1")] }) };
    },
    async watch() {},
  };
  const itens = await listarTipo(kube, pol, "pods");
  assert.deepEqual(itens.map((i: any) => i.nome), ["p1", "p2"]);
  assert.equal(itens[0].containers, "a,b");
});
