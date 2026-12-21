import { test } from "node:test";
import assert from "node:assert/strict";
import { acompanharRollout, aplicarPatch } from "../src/escrita.js";
import { criarHandler } from "../src/handler.js";
import type { KubeApi, Op } from "../src/kube.js";
import type { Pedido, Politica } from "../src/policy.js";
import { auditFalsa } from "./helpers.js";

const CHAVE = "geo_pt_" + "c".repeat(64);
const ACOES = ["reiniciar", "escalar", "rollback", "pausar", "deployment", "configmap", "secret"];
const pol = (extra: Partial<Politica["escrita"]> = {}): Politica => ({
  namespaces: [], tipos: ["deployments", "configmaps", "secrets", "pods"], secretsNamespaces: ["prod"], revelarSecrets: false,
  escrita: { ligada: true, namespaces: ["prod"], acoes: ACOES, maxReplicas: 10, ...extra },
});

const deployment = () => ({
  metadata: { name: "api", namespace: "prod", uid: "u1", resourceVersion: "100", generation: 4, annotations: { "deployment.kubernetes.io/revision": "3" } },
  spec: {
    replicas: 3,
    selector: { matchLabels: { app: "api" } },
    template: {
      metadata: { labels: { app: "api" } },
      spec: { containers: [{ name: "api", image: "reg/api:1", env: [{ name: "LOG_LEVEL", value: "info" }, { name: "API_TOKEN", value: "tok-antigo-123" }],
        resources: { limits: { memory: "256Mi" } } }] },
    },
  },
  status: { observedGeneration: 4, replicas: 3, updatedReplicas: 3, availableReplicas: 3 },
});

/** Cluster de mentira: aplica o JSON Patch de verdade; "extra" simula um webhook que mexe em outra coisa. */
function cluster(objetos: Record<string, any>, o: { extra?: (obj: any) => void } = {}) {
  const patches: { path: string; ops: Op[]; dryRun: boolean }[] = [];
  const kube: KubeApi = {
    async get(path) {
      const k = Object.keys(objetos).find((x) => path.split("?")[0] === x);
      return { status: k ? 200 : 404, body: JSON.stringify(k ? objetos[k] : {}), truncated: false };
    },
    async watch() {},
    async patch(path, ops, opts = {}) {
      patches.push({ path, ops, dryRun: !!opts.dryRun });
      const atual = objetos[path];
      const rv = ops.find((x) => x.path === "/metadata/resourceVersion")?.value;
      if (rv !== atual.metadata.resourceVersion) return { status: 409, body: "{}", truncated: false };
      const novo: any = aplicarPatch(atual, ops);
      o.extra?.(novo);
      if (!opts.dryRun) {
        novo.metadata.resourceVersion = String(Number(atual.metadata.resourceVersion) + 1);
        novo.metadata.generation = (atual.metadata.generation ?? 0) + 1;
        objetos[path] = novo;
      }
      return { status: 200, body: JSON.stringify(novo), truncated: false };
    },
  };
  return { kube, patches, objetos };
}

const DEP = "/apis/apps/v1/namespaces/prod/deployments/api";
const CM = "/api/v1/namespaces/prod/configmaps/cfg";
const SEC = "/api/v1/namespaces/prod/secrets/db";

function ponte(kube: KubeApi, politica = pol(), janela = () => true) {
  const { audit, eventos } = auditFalsa();
  const aplicados: unknown[] = [];
  const tratar = criarHandler(kube, audit, () => politica, Date.now, janela, { chave: CHAVE, aoAplicar: (a) => aplicados.push(a) });
  return { tratar, eventos, aplicados };
}

const pedido = (verbo: "preparar" | "aplicar", nome: string, params: Record<string, unknown>, ns = "prod"): Pedido =>
  ({ id: "1", verbo, tipo: "escrita", namespace: ns, nome, params });

async function preparar(t: ReturnType<typeof ponte>["tratar"], nome: string, params: Record<string, unknown>) {
  const r = await t(pedido("preparar", nome, params));
  assert.equal(r.ok, true, r.erro);
  return r.dados as any;
}
const aplicar = (t: ReturnType<typeof ponte>["tratar"], nome: string, params: Record<string, unknown>, d: any, extra: Record<string, unknown> = {}) =>
  t(pedido("aplicar", nome, { ...params, hash: d.hash, resourceVersion: d.resourceVersion, proposta: 7, ...extra }));

test("imagem: preparar só faz dry-run; o diff mostra só a imagem; aplicar manda o mesmo resourceVersion", async () => {
  const c = cluster({ [DEP]: deployment() });
  const { tratar, aplicados, eventos } = ponte(c.kube);
  const params = { acao: "imagem", container: "api", imagem: "reg/api:2" };
  const d = await preparar(tratar, "api", params);
  assert.ok(c.patches.every((p) => p.dryRun), "nada aplicado");
  assert.deepEqual(d.linhas.filter((l: any) => l.t === "-" || l.t === "+").map((l: any) => l.x.trim()), ["image: reg/api:1", "image: reg/api:2"]);
  assert.ok(!JSON.stringify(d).includes("tok-antigo-123"), "env sensível mascarada");
  assert.deepEqual(d.inverso, { acao: "imagem", container: "api", imagem: "reg/api:1" });

  const r = await aplicar(tratar, "api", params, d);
  assert.equal(r.ok, true, r.erro);
  assert.equal(r.aplicacao, true);
  assert.equal(c.patches.at(-1)!.dryRun, false);
  assert.equal(c.patches.at(-1)!.ops[0].value, "100");
  assert.equal(c.objetos[DEP].spec.template.spec.containers[0].image, "reg/api:2");
  assert.equal(aplicados.length, 1);
  assert.ok(eventos.some((e) => e.evento === "aplicado"));
});

test("qualquer mudança além do pedido é recusada (webhook no dry-run), sem aplicar", async () => {
  for (const extra of [
    (o: any) => { o.spec.replicas = 9; },
    (o: any) => { o.spec.template.spec.containers[0].env.push({ name: "X", value: "1" }); },
    (o: any) => { o.metadata.labels = { novo: "1" }; },
    (o: any) => { o.spec.template.spec.containers[0].image = "outra:1"; },
    (o: any) => { o.spec.template.spec.containers.push({ name: "sidecar", image: "x" }); },
  ]) {
    const c = cluster({ [DEP]: deployment() }, { extra });
    const { tratar } = ponte(c.kube);
    const r = await tratar(pedido("preparar", "api", { acao: "imagem", container: "api", imagem: "reg/api:2" }));
    assert.equal(r.ok, false);
    assert.equal(r.motivo, "recusado");
    assert.ok(c.patches.every((p) => p.dryRun));
  }
});

test("hash, recurso ou resourceVersion diferentes invalidam a aprovação", async () => {
  const c = cluster({ [DEP]: deployment(), [CM]: { metadata: { name: "cfg", resourceVersion: "100" }, data: { A: "1" } } });
  const { tratar } = ponte(c.kube);
  const params = { acao: "imagem", container: "api", imagem: "reg/api:2" };
  const d = await preparar(tratar, "api", params);
  assert.equal((await aplicar(tratar, "api", params, d, { hash: "0".repeat(64) })).status, 409);
  assert.equal((await aplicar(tratar, "api", { ...params, imagem: "reg/api:3" }, d)).status, 409, "outro pedido, mesmo hash");
  assert.equal((await aplicar(tratar, "cfg", { acao: "configmap", chaves: { A: "2" } }, d)).ok, false, "outro recurso");
  // mesma proposta em outro cluster (outro token = outra chave): recusa
  const outra = criarHandler(c.kube, auditFalsa().audit, () => pol(), Date.now, () => true, { chave: "geo_pt_" + "d".repeat(64) });
  assert.equal((await aplicar(outra, "api", params, d)).status, 409);
  c.objetos[DEP].metadata.resourceVersion = "101"; // alguém mexeu por fora
  const r = await aplicar(tratar, "api", params, d);
  assert.equal(r.status, 409);
  assert.match(r.erro!, /conflito/);
  assert.ok(c.patches.every((p) => p.dryRun));
});

test("READ_ONLY=true (cliente sem patch) recusa preparar e aplicar", async () => {
  const c = cluster({ [DEP]: deployment() });
  const soLeitura: KubeApi = { get: c.kube.get, watch: c.kube.watch };
  const { tratar } = ponte(soLeitura);
  for (const verbo of ["preparar", "aplicar"] as const) {
    const r = await tratar(pedido(verbo, "api", { acao: "reiniciar", em: "2026-01-01T00:00:00Z" }));
    assert.equal(r.status, 403);
    assert.match(r.erro!, /READ_ONLY/);
  }
});

test("escrita desligada, namespace fora, ação desligada ou fora da lista e janela fechada são recusados", async () => {
  const c = cluster({ [DEP]: deployment() });
  const casos: [Politica, Pedido][] = [
    [pol({ ligada: false }), pedido("preparar", "api", { acao: "escalar", replicas: 1 })],
    [pol(), pedido("preparar", "api", { acao: "escalar", replicas: 1 }, "hml")],
    [pol({ namespaces: ["kube-system"] }), pedido("preparar", "api", { acao: "escalar", replicas: 1 }, "kube-system")],
    [pol({ acoes: ["reiniciar"] }), pedido("preparar", "api", { acao: "escalar", replicas: 1 })],
    [pol(), pedido("preparar", "api", { acao: "delete" })],
    [pol(), pedido("preparar", "api", { acao: "apply", yaml: "x" })],
    [pol(), { id: "1", verbo: "delete", tipo: "escrita", namespace: "prod", nome: "api", params: { acao: "escalar" } }],
    [{ ...pol(), escrita: undefined }, pedido("preparar", "api", { acao: "escalar", replicas: 1 })],
  ];
  for (const [p, ped] of casos) {
    const r = await ponte(c.kube, p).tratar(ped);
    assert.equal(r.ok, false, JSON.stringify(ped.params));
    assert.equal(r.status, 403);
  }
  assert.equal((await ponte(c.kube, pol(), () => false).tratar(pedido("preparar", "api", { acao: "escalar", replicas: 1 }))).status, 403);
  assert.equal(c.patches.length, 0);
});

test("escalar: acima do máximo recusa; zero marca que para o serviço", async () => {
  const c = cluster({ [DEP]: deployment() });
  const { tratar } = ponte(c.kube, pol({ maxReplicas: 5 }));
  assert.equal((await tratar(pedido("preparar", "api", { acao: "escalar", replicas: 6 }))).ok, false);
  const d = await preparar(tratar, "api", { acao: "escalar", replicas: 0 });
  assert.equal(d.parar, true);
  assert.deepEqual(d.inverso, { acao: "escalar", replicas: 3 });
});

test("reiniciar, pausar e resources mexem só no que foi pedido", async () => {
  const c = cluster({ [DEP]: deployment() });
  const { tratar } = ponte(c.kube);
  const r = await preparar(tratar, "api", { acao: "reiniciar", em: "2026-01-01T00:00:00Z" });
  assert.deepEqual(r.caminhos, ["spec.template.metadata.annotations.kubectl.kubernetes.io/restartedAt"]);
  assert.equal(r.inverso, null);
  assert.deepEqual((await preparar(tratar, "api", { acao: "pausar", pausado: true })).caminhos, ["spec.paused"]);
  const res = await preparar(tratar, "api", { acao: "resources", container: "api", requests: { cpu: "100m" }, limits: { memory: "512Mi" } });
  assert.equal(res.caminhos.length, 2);
  assert.deepEqual(res.inverso, { acao: "resources", container: "api", requests: { cpu: "" }, limits: { memory: "256Mi" } });
});

test("env: diff mascarado; valor sensível não tem desfazer; texto mascarado não volta como valor", async () => {
  const c = cluster({ [DEP]: deployment() });
  const { tratar } = ponte(c.kube);
  const d = await preparar(tratar, "api", { acao: "env", container: "api", mudancas: [{ nome: "API_TOKEN", valor: "tok-novo-999" }] });
  const txt = JSON.stringify(d);
  assert.ok(!txt.includes("tok-novo-999") && !txt.includes("tok-antigo-123"));
  assert.ok(d.linhas.some((l: any) => l.t === "+" && l.x.includes("valor novo, oculto")));
  assert.equal(d.inverso, null);
  const simples = await preparar(tratar, "api", { acao: "env", container: "api", mudancas: [{ nome: "LOG_LEVEL", valor: null }, { nome: "NOVA", valor: "1" }] });
  assert.deepEqual(simples.inverso.mudancas, [{ nome: "LOG_LEVEL", valor: "info" }, { nome: "NOVA", valor: null }]);
  assert.equal((await tratar(pedido("preparar", "api", { acao: "env", container: "api", mudancas: [{ nome: "API_TOKEN", valor: "***" }] }))).ok, false);
});

test("rollback volta o template da revisão anterior", async () => {
  const rs = (rev: number, img: string) => ({
    metadata: { annotations: { "deployment.kubernetes.io/revision": String(rev) }, ownerReferences: [{ kind: "Deployment", name: "api", uid: "u1" }] },
    spec: { template: { metadata: { labels: { app: "api", "pod-template-hash": "abc" } }, spec: { containers: [{ name: "api", image: img }] } } },
  });
  const c = cluster({ [DEP]: deployment(), "/apis/apps/v1/namespaces/prod/replicasets": { items: [rs(1, "reg/api:0"), rs(2, "reg/api:anterior"), rs(3, "reg/api:1")] } });
  const { tratar } = ponte(c.kube);
  const d = await preparar(tratar, "api", { acao: "rollback" });
  assert.ok(d.linhas.some((l: any) => l.t === "+" && l.x.includes("reg/api:anterior")));
  assert.deepEqual(d.inverso, { acao: "rollback", revisao: 3 });
  assert.equal((await aplicar(tratar, "api", { acao: "rollback" }, d)).ok, true);
  assert.deepEqual(c.objetos[DEP].spec.template.metadata.labels, { app: "api" });
});

test("ConfigMap: por chave, sem criar nem remover, com máscara", async () => {
  const c = cluster({ [CM]: { metadata: { name: "cfg", resourceVersion: "5" }, data: { MODO: "a", DB_PASSWORD: "antiga-xyz" } } });
  const { tratar } = ponte(c.kube);
  const d = await preparar(tratar, "cfg", { acao: "configmap", chaves: { DB_PASSWORD: "nova-xyz" } });
  assert.ok(!JSON.stringify(d).includes("antiga-xyz") && !JSON.stringify(d).includes("nova-xyz"));
  assert.equal(d.inverso, null);
  assert.equal((await tratar(pedido("preparar", "cfg", { acao: "configmap", chaves: { OUTRA: "1" } }))).ok, false);
});

test("Secret: diff só com chaves e tamanhos; valor não aparece em resposta nem auditoria", async () => {
  const b = (s: string) => Buffer.from(s).toString("base64");
  const c = cluster({ [SEC]: { metadata: { name: "db", resourceVersion: "9" }, data: { DB_PASSWORD: b("senha-velha-1234"), DB_USER: b("app") } } });
  const { tratar, eventos } = ponte(c.kube);
  const params = { acao: "secret", chaves: { DB_PASSWORD: "senha-nova-567890" } };
  const d = await preparar(tratar, "db", params);
  assert.deepEqual(d.linhas.filter((l: any) => l.t !== "@").map((l: any) => [l.t, l.extra]), [["-", "16 B"], ["+", "17 B"], ["=", "3 B"]]);
  assert.equal(d.inverso, null);
  assert.equal((await aplicar(tratar, "db", params, d)).ok, true);
  const tudo = JSON.stringify([d, eventos]);
  for (const v of ["senha-nova-567890", "senha-velha-1234", b("senha-nova-567890")]) assert.ok(!tudo.includes(v), v);
  assert.equal(c.objetos[SEC].data.DB_PASSWORD, b("senha-nova-567890"));
  assert.equal((await ponte(c.kube, { ...pol(), secretsNamespaces: [] }).tratar(pedido("preparar", "db", params))).status, 403);
});

test("rollout: concluído quando todas as réplicas estão disponíveis; falha quando não progride", async () => {
  const ok = cluster({ [DEP]: deployment() });
  const semEspera = { dormir: async () => {} };
  assert.equal((await acompanharRollout(ok.kube, "prod", "api", 4, semEspera)).estado, "concluido");
  const ruim: any = deployment();
  ruim.status.conditions = [{ type: "Progressing", status: "False", reason: "ProgressDeadlineExceeded" }];
  assert.deepEqual(await acompanharRollout(cluster({ [DEP]: ruim }).kube, "prod", "api", 4, semEspera), { estado: "falhou", detalhe: "ProgressDeadlineExceeded" });
});
