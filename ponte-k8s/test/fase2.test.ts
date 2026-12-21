import { test } from "node:test";
import assert from "node:assert/strict";
import { criarHandler } from "../src/handler.js";
import { listarTipo } from "../src/leitura.js";
import { sanitizarSecret, mascararConfigMap, mascararObjeto } from "../src/mask.js";
import { dentroDaJanela, lerJanela } from "../src/janela.js";
import { loadConfig } from "../src/config.js";
import { verificarAcessoSecrets } from "../src/acesso.js";
import { executar } from "../src/transport.js";
import { resumirCronJob, resumirIngress, resumirJob, resumirPvc, resumirSecret, resumirStatefulSet } from "../src/summarize.js";
import type { Politica } from "../src/policy.js";
import { auditFalsa, kubeFalso } from "./helpers.js";

const VALOR = "Xk9#mQ2vLr8$tZ4n-VALOR-SECRETO";
const b64 = (s: string) => Buffer.from(s).toString("base64");
const TIPOS = ["pods", "deployments", "secrets", "configmaps", "services"];
const pol: Politica = { namespaces: ["prod", "hml"], tipos: TIPOS, secretsNamespaces: ["prod"], revelarSecrets: true };
const secretJson = JSON.stringify({
  metadata: { name: "db", namespace: "prod", managedFields: [1], annotations: { "kubectl.kubernetes.io/last-applied-configuration": "{x}" } },
  type: "Opaque",
  data: { DB_PASSWORD: b64(VALOR), DB_HOST: b64("db.interno") },
});

test("Secret: detalhe e lista nunca trazem valor, só chave e tamanho", async () => {
  const { audit, eventos } = auditFalsa();
  const { kube } = kubeFalso({ "/api/v1/namespaces/prod/secrets/db": { body: secretJson }, "/api/v1/namespaces/prod/secrets": { body: JSON.stringify({ items: JSON.parse(`[${secretJson}]`) }) } });
  const tratar = criarHandler(kube, audit, () => pol);
  const r = await tratar({ id: "1", verbo: "get", tipo: "secrets", namespace: "prod", nome: "db" });
  assert.equal(r.ok, true);
  const txt = JSON.stringify(r.dados);
  assert.ok(!txt.includes(VALOR) && !txt.includes(b64(VALOR)) && !txt.includes("db.interno") && !txt.includes(b64("db.interno")));
  assert.ok(txt.includes("DB_PASSWORD") && txt.includes(`•••• (${Buffer.byteLength(VALOR)} B)`));
  assert.ok(!txt.includes("last-applied") && !txt.includes("managedFields"));

  const itens = await listarTipo(kube, pol, "secrets");
  assert.equal(itens.length, 1);
  const lista = JSON.stringify(itens);
  assert.ok(!lista.includes(VALOR) && !lista.includes(b64(VALOR)));
  assert.equal(itens[0].chaves, 2);
  assert.match(String(itens[0].chavesLista), /DB_PASSWORD \(\d+ B\)/);
  assert.ok(!JSON.stringify(eventos).includes(VALOR));
});

test("Secrets só são lidos nos namespaces liberados para Secrets", async () => {
  const { audit } = auditFalsa();
  const { kube, chamadas } = kubeFalso();
  const tratar = criarHandler(kube, audit, () => pol);
  assert.equal((await tratar({ id: "1", verbo: "get", tipo: "secrets", namespace: "hml", nome: "db" })).status, 403);
  assert.equal((await tratar({ id: "2", verbo: "get", tipo: "secrets", namespace: "kube-system", nome: "db" })).status, 403);
  const semLista: Politica = { ...pol, secretsNamespaces: [] };
  assert.deepEqual(await listarTipo(kube, semLista, "secrets"), []);
  const semTipo: Politica = { ...pol, tipos: ["pods"] };
  assert.equal((await criarHandler(kube, audit, () => semTipo)({ id: "3", verbo: "get", tipo: "secrets", namespace: "prod", nome: "db" })).status, 403);
  assert.equal(chamadas.length, 0, "nada chegou ao cluster");
});

test("revelar: devolve só a chave pedida, e só com a permissão ligada", async () => {
  const { audit, eventos } = auditFalsa();
  const { kube } = kubeFalso({ "/api/v1/namespaces/prod/secrets/db": { body: secretJson } });
  const pedido = { id: "1", verbo: "get", tipo: "secrets/valor", namespace: "prod", nome: "db", params: { chave: "DB_PASSWORD" } };
  const r = await criarHandler(kube, audit, () => pol)(pedido);
  assert.equal(r.ok, true);
  assert.deepEqual(r.dados, { valor: VALOR, binario: false, bytes: Buffer.byteLength(VALOR) });
  assert.ok(!JSON.stringify(eventos).includes(VALOR), "a auditoria da Ponte nunca tem o valor");
  assert.ok(eventos.some((e) => e.evento === "revelacao" && String(e.alvo).includes("db#DB_PASSWORD")));

  const desligado: Politica = { ...pol, revelarSecrets: false };
  const nega = await criarHandler(kube, audit, () => desligado)(pedido);
  assert.equal(nega.status, 403);
  assert.ok(!JSON.stringify(nega).includes(VALOR));
  for (const ruim of [{ chave: "../x" }, { chave: "" }, {}, { chave: 5 }]) {
    assert.equal((await criarHandler(kube, audit, () => pol)({ ...pedido, params: ruim as any })).status, 403);
  }
  assert.equal((await criarHandler(kube, audit, () => pol)({ ...pedido, namespace: "hml" })).status, 403, "namespace fora da lista de Secrets");
  const inexistente = await criarHandler(kube, audit, () => pol)({ ...pedido, params: { chave: "NAO_EXISTE" } });
  assert.equal(inexistente.status, 404);
});

test("revelar binário devolve só o tamanho", async () => {
  const { audit } = auditFalsa();
  const bin = Buffer.from([0xff, 0xfe, 0x00, 0x80]).toString("base64");
  const { kube } = kubeFalso({ "/api/v1/namespaces/prod/secrets/db": { body: JSON.stringify({ data: { K: bin } }) } });
  const r = await criarHandler(kube, audit, () => pol)({ id: "1", verbo: "get", tipo: "secrets/valor", namespace: "prod", nome: "db", params: { chave: "K" } });
  assert.deepEqual(r.dados, { binario: true, bytes: 4 });
});

test("erro de JSON em pedido de Secret não repassa pedaço do conteúdo", async () => {
  const { audit, eventos } = auditFalsa();
  const { kube } = kubeFalso({ "/api/v1/namespaces/prod/secrets/db": { body: `{"data": {"K": "${VALOR}"` } });
  const r = await criarHandler(kube, audit, () => pol)({ id: "1", verbo: "get", tipo: "secrets/valor", namespace: "prod", nome: "db", params: { chave: "K" } });
  assert.equal(r.ok, false);
  assert.ok(!JSON.stringify(r).includes(VALOR) && !JSON.stringify(eventos).includes(VALOR));
});

test("revelar env: valor direto de pod ou Deployment; valueFrom não", async () => {
  const { audit } = auditFalsa();
  const pod = { spec: { containers: [{ name: "app", env: [{ name: "TOKEN_X", value: VALOR }, { name: "S", valueFrom: { secretKeyRef: { name: "a", key: "b" } } }] }] } };
  const dep = { spec: { template: { spec: pod.spec } } };
  const { kube } = kubeFalso({ "/api/v1/namespaces/prod/pods/p1": { body: JSON.stringify(pod) }, "/apis/apps/v1/namespaces/prod/deployments/api": { body: JSON.stringify(dep) } });
  const t = criarHandler(kube, audit, () => pol);
  const base = { id: "1", verbo: "get", tipo: "env/valor", namespace: "prod" };
  assert.equal((await t({ ...base, nome: "p1", params: { recurso: "pods", container: "app", env: "TOKEN_X" } })).ok, true);
  assert.equal(((await t({ ...base, nome: "api", params: { recurso: "deployments", container: "app", env: "TOKEN_X" } })).dados as any).valor, VALOR);
  assert.equal((await t({ ...base, nome: "p1", params: { recurso: "pods", container: "app", env: "S" } })).status, 404);
  assert.equal((await t({ ...base, nome: "p1", params: { recurso: "secrets", container: "app", env: "S" } })).status, 403);
  assert.equal((await criarHandler(kube, audit, () => ({ ...pol, revelarSecrets: false }))({ ...base, nome: "p1", params: { recurso: "pods", container: "app", env: "TOKEN_X" } })).status, 403);
});

test("ConfigMap mostra valores, mas com a máscara de segredos", () => {
  const o: any = mascararConfigMap({ metadata: { name: "c" }, data: { LOG: "info", DB_PASSWORD: "hunter2", "app.ini": "url=postgres://u:senha123@h/x\nok=1", ConnectionString: "Server=a;Password=abc123" }, binaryData: { B: "AAAA" } });
  assert.equal(o.data.LOG, "info");
  const s = JSON.stringify(o);
  assert.ok(!s.includes("hunter2") && !s.includes("senha123") && !s.includes("abc123") && !s.includes("AAAA"));
  assert.ok(s.includes("ok=1"));
});

test("env com valor direto que parece segredo é mascarada", () => {
  const s = JSON.stringify(mascararObjeto({ env: [{ name: "DATABASE_URL", value: "postgres://u:senha123@h/db" }, { name: "REGIAO", value: "sa-east-1" }] }));
  assert.ok(!s.includes("senha123") && s.includes("sa-east-1"));
});

test("sanitizarSecret mantém chave e tamanho, nunca valor (data e stringData)", () => {
  const o: any = sanitizarSecret({ data: { A: b64("12345") }, stringData: { B: "abc" }, type: "Opaque" });
  assert.equal(o.data.A, "•••• (5 B)");
  assert.equal(o.stringData.B, "•••• (3 B)");
});

test("resumos novos: alertas de Job, CronJob, PVC, StatefulSet e Ingress", () => {
  assert.equal(resumirJob({ metadata: { name: "j" }, status: { conditions: [{ type: "Failed", status: "True" }] } }).alerta, "Job falhado");
  assert.equal(resumirJob({ metadata: { name: "j" }, status: { conditions: [{ type: "Complete", status: "True" }], succeeded: 1 } }).estado, "Completo");
  assert.equal(resumirCronJob({ metadata: { name: "c" }, spec: { suspend: true, schedule: "* * * * *" } }).alerta, "CronJob suspenso");
  const velho = new Date(Date.now() - 600_000).toISOString();
  assert.equal(resumirPvc({ metadata: { name: "v", creationTimestamp: velho }, status: { phase: "Pending" } }).alerta, "PVC pendente");
  assert.equal(resumirPvc({ metadata: { name: "v", creationTimestamp: new Date().toISOString() }, status: { phase: "Pending" } }).alerta, null, "recém-criado não alerta");
  assert.equal(resumirStatefulSet({ metadata: { name: "s" }, spec: { replicas: 3 }, status: { readyReplicas: 2 } }).alerta, "Incompleto");
  assert.equal(resumirIngress({ metadata: { name: "i" }, spec: { rules: [{ host: "a.com", http: { paths: [{ backend: { service: { name: "api" } } }] } }] } }).alerta, null);
  assert.equal(resumirIngress({ metadata: { name: "i" }, spec: { rules: [{ host: "a.com" }] } }).alerta, "Sem backend");
  const s = resumirSecret({ metadata: { name: "x" }, type: "kubernetes.io/tls", data: { "tls.key": b64(VALOR) } });
  assert.equal(s.estado, "TLS");
  assert.ok(!JSON.stringify(s).includes(VALOR));
});

test("pods e workloads informam Secrets e ConfigMaps que usam (para o 'Usado por')", async () => {
  const { resumirPod } = await import("../src/summarize.js");
  const p: any = resumirPod({
    metadata: { name: "api-7d9c6b8f5-x2kqp", namespace: "prod", labels: { app: "api" }, ownerReferences: [{ kind: "ReplicaSet", name: "api-7d9c6b8f5", controller: true }] },
    spec: { containers: [{ name: "a", env: [{ name: "P", valueFrom: { secretKeyRef: { name: "db-credentials", key: "P" } } }], envFrom: [{ configMapRef: { name: "cfg" } }] }],
      volumes: [{ name: "v", persistentVolumeClaim: { claimName: "dados" } }] },
  });
  assert.equal(p.dono, "Deployment/api");
  assert.equal(p.usaSecrets, "db-credentials");
  assert.equal(p.usaConfigMaps, "cfg");
  assert.equal(p.pvcs, "dados");
  assert.equal(p.labels, "app=api");
});

// ---------- janela ----------

test("janela da Ponte: dentro, fora, fuso e meia-noite", () => {
  const j = lerJanela({ WINDOW_START: "06:00", WINDOW_END: "22:00", TZ: "America/Sao_Paulo" })!;
  assert.equal(dentroDaJanela(j, new Date("2026-01-05T09:00:00Z")), true); // 06:00 em SP
  assert.equal(dentroDaJanela(j, new Date("2026-01-05T08:59:00Z")), false);
  assert.equal(dentroDaJanela(j, new Date("2026-01-06T00:59:00Z")), true); // 21:59 em SP
  assert.equal(dentroDaJanela(j, new Date("2026-01-06T01:00:00Z")), false); // 22:00 em SP
  const noite = lerJanela({ WINDOW_START: "22:00", WINDOW_END: "06:00", TZ: "UTC" })!;
  assert.equal(dentroDaJanela(noite, new Date("2026-01-05T23:00:00Z")), true);
  assert.equal(dentroDaJanela(noite, new Date("2026-01-05T12:00:00Z")), false);
  assert.equal(dentroDaJanela(undefined), true, "sem janela: sempre ligada");
});

test("config da janela: ambos ou nenhum, HH:MM, fuso válido, padrão São Paulo", () => {
  const base = { GEOMIS_URL: "https://g.exemplo.com", GEOMIS_TOKEN: "geo_pt_" + "a".repeat(64), READ_ONLY: "true" };
  assert.equal(loadConfig(base).janela, undefined);
  assert.equal(loadConfig({ ...base, WINDOW_START: "06:00", WINDOW_END: "22:00" }).janela?.tz, "America/Sao_Paulo");
  assert.throws(() => loadConfig({ ...base, WINDOW_START: "06:00" }), /WINDOW/);
  assert.throws(() => loadConfig({ ...base, WINDOW_START: "6h", WINDOW_END: "22:00" }), /WINDOW/);
  assert.throws(() => loadConfig({ ...base, WINDOW_START: "06:00", WINDOW_END: "06:00" }), /iguais/);
  assert.throws(() => loadConfig({ ...base, WINDOW_START: "06:00", WINDOW_END: "22:00", TZ: "Marte/Olympus" }), /TZ/);
});

test("fora da janela a Ponte recusa tudo, sem tocar no cluster", async () => {
  const { audit } = auditFalsa();
  const { kube, chamadas } = kubeFalso({ "/api/v1/namespaces/prod/pods/p": { body: "{}" } });
  const fora = criarHandler(kube, audit, () => pol, Date.now, () => false);
  const r = await fora({ id: "1", verbo: "get", tipo: "pods", namespace: "prod", nome: "p" });
  assert.equal(r.ok, false);
  assert.equal(r.motivo, "recusado");
  assert.equal(chamadas.length, 0);
});

test("423 do Geomis: a Ponte espera, não conta como token recusado e não reconecta em loop", async () => {
  const { audit, eventos } = auditFalsa();
  const ctl = new AbortController();
  const dormidos: number[] = [];
  let chamadas = 0;
  const f = (async () => { chamadas++; if (chamadas >= 3) ctl.abort(); return new Response(JSON.stringify({ message: "fora da janela" }), { status: 423 }); }) as unknown as typeof fetch;
  const cfg = loadConfig({ GEOMIS_URL: "https://g.exemplo.com", GEOMIS_TOKEN: "geo_pt_" + "a".repeat(64), READ_ONLY: "true" });
  await executar(cfg, { fetch: f, audit, dormir: async (ms) => { dormidos.push(ms); }, tratar: async (p) => ({ id: p.id, ok: true, status: 200 }), aoPolitica: () => {} }, ctl.signal);
  assert.ok(eventos.some((e) => e.evento === "geomis_fora_da_janela"));
  assert.ok(!eventos.some((e) => e.evento === "token_recusado"));
  assert.ok(dormidos.every((d) => d >= 30_000));
});

test("abort da sessão descarta a resposta em andamento", async () => {
  const { audit } = auditFalsa();
  const ctl = new AbortController();
  const respostas: string[] = [];
  let polls = 0;
  const f = (async (url: URL, init: RequestInit) => {
    if (url.pathname.endsWith("/conectar")) return new Response("{}", { status: 200 });
    if (url.pathname.endsWith("/poll")) {
      polls++;
      if (polls === 1) return new Response(JSON.stringify({ pedidos: [{ id: "p1", verbo: "get", tipo: "pods", namespace: "prod", nome: "x" }] }), { status: 200 });
      await new Promise((ok) => setTimeout(ok, 30));
      return new Response(JSON.stringify({ pedidos: [] }), { status: 200 });
    }
    if (url.pathname.endsWith("/resposta")) respostas.push(String(init.body));
    return new Response(null, { status: 204 });
  }) as unknown as typeof fetch;
  const cfg = loadConfig({ GEOMIS_URL: "https://g.exemplo.com", GEOMIS_TOKEN: "geo_pt_" + "a".repeat(64), READ_ONLY: "true" });
  await executar(cfg, {
    fetch: f, audit, dormir: async () => {},
    tratar: async (p) => { ctl.abort(); return { id: p.id, ok: true, status: 200, dados: { valor: VALOR } }; },
    aoPolitica: () => {},
  }, ctl.signal);
  await new Promise((ok) => setTimeout(ok, 50));
  assert.equal(respostas.length, 0, "a janela fechou: a resposta em andamento não é enviada");
});

// ---------- acesso a Secrets além do liberado ----------

test("avisa quando a service account lê Secrets de todos os namespaces ou de namespaces não liberados", async () => {
  const todos = kubeFalso({ "/api/v1/secrets?limit=1": { body: "{}", status: 200 } });
  assert.deepEqual(await verificarAcessoSecrets(todos.kube, pol), { global: true, namespaces: [] });

  const alguns = kubeFalso({
    "/api/v1/secrets?limit=1": { body: "{}", status: 403 },
    "/api/v1/namespaces?limit=100": { body: JSON.stringify({ items: [{ metadata: { name: "prod" } }, { metadata: { name: "hml" } }, { metadata: { name: "kube-system" } }] }) },
    "/api/v1/namespaces/hml/secrets?limit=1": { body: "{}", status: 200 },
    "/api/v1/namespaces/kube-system/secrets?limit=1": { body: "{}", status: 403 },
    "/api/v1/namespaces/prod/secrets?limit=1": { body: "{}", status: 200 },
  });
  assert.deepEqual(await verificarAcessoSecrets(alguns.kube, pol), { global: false, namespaces: ["hml"] }, "prod está liberado: não é excesso");

  const nada = kubeFalso({ "/api/v1/secrets?limit=1": { body: "{}", status: 403 }, "/api/v1/namespaces?limit=100": { body: "{}", status: 403 } });
  assert.deepEqual(await verificarAcessoSecrets(nada.kube, { ...pol, secretsNamespaces: [] }), { global: false, namespaces: [] });
});
