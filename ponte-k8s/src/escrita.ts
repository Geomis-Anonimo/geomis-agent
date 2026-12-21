/**
 * Escrita no cluster (fase 3, REGRAS.md 24). Só existe uma lista fixa de ações, cada uma vira um JSON Patch pontual
 * (nunca apply de manifesto). Antes de devolver o diff, e de novo antes de aplicar:
 * 1. o patch é conferido em memória (só os caminhos pedidos mudam);
 * 2. o servidor faz um dry-run e o resultado é comparado com o esperado (webhook que mexa em outra coisa = recusa);
 * 3. o hash (HMAC com o token da Ponte) amarra ação, recurso, resourceVersion, patch e diff.
 * Valores de Secret nunca entram no diff, no erro nem na auditoria.
 */
import { createHmac, timingSafeEqual } from "node:crypto";
import { stringify } from "yaml";
import type { KubeApi, KubeResp, Op } from "./kube.js";
import { caminho } from "./leitura.js";
import { mascarar, mascararConfigMap, mascararObjeto, OCULTO } from "./mask.js";
import { ACOES, type Pedido, type Politica } from "./policy.js";

type Obj = Record<string, any>;
/** Uma linha do diff: "=" igual, "-" sai, "+" entra, "@" cabeçalho de trecho. n/d = número da linha antes/depois. */
export interface Linha { t: "=" | "-" | "+" | "@"; x: string; n?: number; d?: number; extra?: string }

export class ErroEscrita extends Error {
  constructor(public status: number, mensagem: string, public recusado = false) {
    super(mensagem);
  }
}
const recusa = (m: string, status = 403) => new ErroEscrita(status, m, true);

export interface Contexto { kube: KubeApi; politica: Politica; chave: string }

export interface Preparado {
  resourceVersion: string;
  hash: string;
  linhas: Linha[];
  /** Caminhos alterados (nunca valores), para a tela de verificações. */
  caminhos: string[];
  /** Pedido que desfaz esta mudança, ou null (Secret, valor sensível, reinício). */
  inverso: Obj | null;
  /** Escala para 0: para o serviço. */
  parar: boolean;
}

export interface Aplicado {
  proposta: number;
  namespace: string;
  nome: string;
  geracao: number;
  acompanhar: boolean;
  hash: string;
}

const MAX_OBJETO = 1_500_000;
const MAX_VALOR = 65_536;
const MAX_LINHAS = 4000;
const CHAVE = /^[-._a-zA-Z0-9]{1,253}$/;
const ENV = /^[-._a-zA-Z][-._a-zA-Z0-9]{0,252}$/;
const IMAGEM = /^[a-z0-9][a-z0-9._\-/:]{0,300}(@sha256:[0-9a-f]{64})?$/i;
const QUANTIDADE = /^[0-9]+(\.[0-9]+)?(m|k|Ki|M|Mi|G|Gi|T|Ti)?$/;
const REINICIO = "kubectl.kubernetes.io/restartedAt";
const HASH_POD = "pod-template-hash";

const esc = (s: string) => s.replace(/~/g, "~0").replace(/\//g, "~1");
const desesc = (s: string) => s.replace(/~1/g, "/").replace(/~0/g, "~");
const clonar = <T>(o: T): T => JSON.parse(JSON.stringify(o));
const objeto = (v: unknown): v is Obj => !!v && typeof v === "object" && !Array.isArray(v);

/** Aplica o patch numa cópia (só as operações que este arquivo gera). */
export function aplicarPatch(doc: Obj, ops: Op[]): Obj {
  const out = clonar(doc);
  for (const o of ops) {
    const partes = o.path.slice(1).split("/").map(desesc);
    const ultimo = partes.pop() as string;
    let pai: any = out;
    for (const p of partes) pai = pai?.[p];
    if (pai == null) throw new ErroEscrita(409, "o recurso não tem o campo esperado");
    if (o.op === "test") {
      if (JSON.stringify(pai[ultimo]) !== JSON.stringify(o.value)) throw new ErroEscrita(409, "o recurso mudou");
    } else if (o.op === "remove") {
      if (Array.isArray(pai)) pai.splice(Number(ultimo), 1);
      else delete pai[ultimo];
    } else if (Array.isArray(pai)) {
      if (ultimo === "-") pai.push(clonar(o.value));
      else pai[Number(ultimo)] = clonar(o.value);
    } else {
      pai[ultimo] = clonar(o.value);
    }
  }
  return out;
}

/** Vazio, nulo e ausente são a mesma coisa para o servidor (omitempty). */
function podar(v: unknown): unknown {
  if (Array.isArray(v)) return v.length ? v.map(podar) : undefined;
  if (objeto(v)) {
    const e = Object.entries(v).map(([k, x]) => [k, podar(x)] as const).filter(([, x]) => x !== undefined);
    return e.length ? Object.fromEntries(e) : undefined;
  }
  return v === null || v === "" ? undefined : v;
}

const nomeados = (v: unknown): v is Obj[] =>
  Array.isArray(v) && v.every((x) => objeto(x) && typeof x.name === "string") && new Set(v.map((x: any) => x.name)).size === v.length;

/** Caminhos que mudaram entre dois objetos. Listas com "name" (containers, env...) são comparadas por nome e pela ordem. */
export function caminhosMudados(a: unknown, b: unknown, base: string[] = []): string[][] {
  if (JSON.stringify(a) === JSON.stringify(b)) return [];
  if ((nomeados(a) && (nomeados(b) || b === undefined)) || (a === undefined && nomeados(b))) {
    const la = (a ?? []) as Obj[], lb = (b ?? []) as Obj[];
    const out: string[][] = [];
    const nomes = [...new Set([...la, ...lb].map((x) => x.name as string))];
    for (const n of nomes) out.push(...caminhosMudados(la.find((x) => x.name === n), lb.find((x) => x.name === n), [...base, `name=${n}`]));
    const comuns = (l: Obj[], outra: Obj[]) => l.map((x) => x.name).filter((n) => outra.some((y) => y.name === n)).join(",");
    if (comuns(la, lb) !== comuns(lb, la)) out.push([...base, "(ordem)"]);
    return out;
  }
  if (objeto(a) && objeto(b) || (a === undefined && objeto(b)) || (b === undefined && objeto(a))) {
    const oa = (a ?? {}) as Obj, ob = (b ?? {}) as Obj;
    const chaves = [...new Set([...Object.keys(oa), ...Object.keys(ob)])];
    return chaves.flatMap((k) => caminhosMudados(oa[k], ob[k], [...base, k]));
  }
  return [base];
}

/** Só o conteúdo que importa: sem status e sem os campos de controle que o servidor atualiza sozinho. */
function comparavel(o: Obj): Obj {
  const c = clonar(o);
  delete c.status;
  if (c.metadata) {
    delete c.metadata.resourceVersion;
    delete c.metadata.generation;
    delete c.metadata.managedFields;
  }
  return (podar(c) ?? {}) as Obj;
}

const sob = (p: string[], prefixo: string[]) => prefixo.every((s, i) => p[i] === s);
const legivel = (p: string[]) => p.join(".").replace(/\.name=([^.]+)/g, "[name=$1]");

interface Plano {
  ops: Op[];
  permitidos: string[][];
  inverso: Obj | null;
  parar: boolean;
}

function inteiro(v: unknown, min: number, max: number): number {
  if (typeof v !== "number" || !Number.isInteger(v) || v < min || v > max) throw recusa("número inválido", 400);
  return v;
}

const sensivel = (nome: string, valor: string) =>
  (mascararObjeto({ name: nome, value: valor }) as Obj).value !== valor || (mascararObjeto({ [nome]: valor }) as Obj)[nome] !== valor;

/** Valor com a marca de máscara que não existia antes = alguém mandou de volta o texto mascarado da tela. */
const voltouMascarado = (novo: string, atual: string) =>
  novo === "***" || (novo.includes("***") && !atual.includes("***")) || (novo.includes(OCULTO) && !atual.includes(OCULTO));

function container(obj: Obj, nome: unknown): { i: number; c: Obj; base: string; caminho: string[] } {
  const lista: Obj[] = obj.spec?.template?.spec?.containers ?? [];
  const i = lista.findIndex((c) => c.name === nome);
  if (i < 0) throw recusa("container não encontrado", 404);
  return { i, c: lista[i], base: `/spec/template/spec/containers/${i}`, caminho: ["spec", "template", "spec", "containers", `name=${lista[i].name}`] };
}

async function lerJson(kube: KubeApi, path: string): Promise<Obj> {
  const r = await kube.get(path, { maxBytes: MAX_OBJETO, timeoutMs: 10_000 });
  if (r.truncated) throw new ErroEscrita(413, "recurso grande demais");
  if (r.status !== 200) throw new ErroEscrita(r.status === 404 ? 404 : r.status === 403 ? 403 : 502, `o cluster respondeu ${r.status}`);
  return JSON.parse(r.body);
}

/** Monta o patch da ação a partir do objeto atual. Nada além do que a ação precisa. */
async function planejar(ctx: Contexto, ped: Pedido, obj: Obj): Promise<Plano> {
  const p = (ped.params ?? {}) as Obj;
  const acao = String(p.acao);
  switch (acao) {
    case "reiniciar": {
      if (obj.spec?.paused) throw recusa("o rollout está pausado: retome antes de reiniciar", 409);
      const em = String(p.em ?? "");
      if (!/^\d{4}-\d{2}-\d{2}T[\d:.]+Z$/.test(em)) throw recusa("pedido inválido", 400);
      const meta = obj.spec.template.metadata;
      const ops: Op[] = meta?.annotations
        ? [{ op: "add", path: `/spec/template/metadata/annotations/${esc(REINICIO)}`, value: em }]
        : meta
          ? [{ op: "add", path: "/spec/template/metadata/annotations", value: { [REINICIO]: em } }]
          : [{ op: "add", path: "/spec/template/metadata", value: { annotations: { [REINICIO]: em } } }];
      return { ops, permitidos: [["spec", "template", "metadata", "annotations", REINICIO]], inverso: null, parar: false };
    }
    case "escalar": {
      const max = ctx.politica.escrita?.maxReplicas ?? 10;
      const n = inteiro(p.replicas, 0, 10_000);
      if (n > max) throw recusa(`acima do máximo de ${max} réplicas deste cluster`);
      const atual = obj.spec?.replicas ?? 1;
      if (n === atual) throw recusa("o Deployment já tem esse número de réplicas", 400);
      return { ops: [{ op: "add", path: "/spec/replicas", value: n }], permitidos: [["spec", "replicas"]], inverso: { acao, replicas: atual }, parar: n === 0 };
    }
    case "pausar": {
      const pausado = p.pausado === true;
      if (!!obj.spec?.paused === pausado) throw recusa(pausado ? "o rollout já está pausado" : "o rollout não está pausado", 400);
      const ops: Op[] = pausado ? [{ op: "add", path: "/spec/paused", value: true }] : [{ op: "remove", path: "/spec/paused" }];
      return { ops, permitidos: [["spec", "paused"]], inverso: { acao, pausado: !pausado }, parar: false };
    }
    case "rollback": {
      if (obj.spec?.paused) throw recusa("o rollout está pausado: retome antes do rollback", 409);
      const rotulos = Object.entries(obj.spec?.selector?.matchLabels ?? {}).map(([k, v]) => `${k}=${v}`).join(",");
      const lista = await lerJson(ctx.kube, `/apis/apps/v1/namespaces/${encodeURIComponent(ped.namespace!)}/replicasets?labelSelector=${encodeURIComponent(rotulos)}`);
      const revisao = (o: Obj) => Number(o.metadata?.annotations?.["deployment.kubernetes.io/revision"] ?? 0);
      const meus: Obj[] = (lista.items ?? []).filter((rs: Obj) => (rs.metadata?.ownerReferences ?? [])
        .some((r: Obj) => r.kind === "Deployment" && r.name === obj.metadata?.name && (!obj.metadata?.uid || r.uid === obj.metadata.uid)));
      const atual = revisao(obj);
      const alvo = p.revisao == null
        ? meus.filter((rs) => revisao(rs) < atual).sort((a, b) => revisao(b) - revisao(a))[0]
        : meus.find((rs) => revisao(rs) === inteiro(p.revisao, 1, 1_000_000));
      if (!alvo?.spec?.template) throw recusa("revisão anterior não encontrada", 404);
      const template = clonar(alvo.spec.template);
      if (template.metadata?.labels) delete template.metadata.labels[HASH_POD];
      return { ops: [{ op: "replace", path: "/spec/template", value: template }], permitidos: [["spec", "template"]], inverso: atual ? { acao, revisao: atual } : null, parar: false };
    }
    case "imagem": {
      const imagem = String(p.imagem ?? "");
      if (!IMAGEM.test(imagem)) throw recusa("imagem inválida", 400);
      const c = container(obj, p.container);
      if (c.c.image === imagem) throw recusa("o container já usa essa imagem", 400);
      return { ops: [{ op: "test", path: `${c.base}/name`, value: c.c.name }, { op: "replace", path: `${c.base}/image`, value: imagem }],
        permitidos: [[...c.caminho, "image"]], inverso: { acao, container: c.c.name, imagem: c.c.image }, parar: false };
    }
    case "env": {
      const c = container(obj, p.container);
      const mudancas: Obj[] = Array.isArray(p.mudancas) ? p.mudancas : [];
      if (mudancas.length < 1 || mudancas.length > 50 || new Set(mudancas.map((m) => m?.nome)).size !== mudancas.length) throw recusa("variáveis inválidas", 400);
      const env: Obj[] = c.c.env ?? [];
      const ops: Op[] = [{ op: "test", path: `${c.base}/name`, value: c.c.name }];
      const novas: Obj[] = [], remover: number[] = [], volta: Obj[] = [];
      let reversivel = true;
      for (const m of mudancas) {
        if (typeof m?.nome !== "string" || !ENV.test(m.nome)) throw recusa("nome de variável inválido", 400);
        if (m.valor !== null && (typeof m.valor !== "string" || Buffer.byteLength(m.valor) > MAX_VALOR)) throw recusa("valor inválido", 400);
        const i = env.findIndex((e) => e.name === m.nome);
        const antes = env[i];
        if (antes?.valueFrom) throw recusa(`a variável ${m.nome} vem de um Secret ou ConfigMap: edite a origem`, 400);
        if (m.valor === null) {
          if (i < 0) throw recusa(`a variável ${m.nome} não existe`, 404);
          remover.push(i);
        } else {
          if (voltouMascarado(m.valor, String(antes?.value ?? ""))) throw recusa(`digite o valor novo de ${m.nome} (o texto mascarado não vale)`, 400);
          if (antes && String(antes.value ?? "") === m.valor) throw recusa(`${m.nome} já tem esse valor`, 400);
          if (i < 0) novas.push({ name: m.nome, value: m.valor });
          else ops.push({ op: "add", path: `${c.base}/env/${i}/value`, value: m.valor });
        }
        if (antes && sensivel(m.nome, String(antes.value ?? ""))) reversivel = false;
        volta.push({ nome: m.nome, valor: antes ? String(antes.value ?? "") : null });
      }
      for (const i of remover.sort((a, b) => b - a)) ops.push({ op: "remove", path: `${c.base}/env/${i}` });
      if (novas.length && !c.c.env) ops.push({ op: "add", path: `${c.base}/env`, value: novas });
      else for (const n of novas) ops.push({ op: "add", path: `${c.base}/env/-`, value: n });
      return { ops, permitidos: mudancas.map((m) => [...c.caminho, "env", `name=${m.nome}`]),
        inverso: reversivel ? { acao, container: c.c.name, mudancas: volta } : null, parar: false };
    }
    case "resources": {
      const c = container(obj, p.container);
      const ops: Op[] = [{ op: "test", path: `${c.base}/name`, value: c.c.name }];
      const permitidos: string[][] = [];
      const inverso: Obj = { acao, container: c.c.name };
      const recursos = clonar(c.c.resources ?? {}) as Obj;
      for (const bloco of ["requests", "limits"]) {
        const pedido = p[bloco];
        if (pedido == null) continue;
        if (!objeto(pedido)) throw recusa("resources inválidos", 400);
        for (const [k, v] of Object.entries(pedido)) {
          if (k !== "cpu" && k !== "memory") throw recusa("só cpu e memory", 400);
          if (typeof v !== "string" || (v !== "" && !QUANTIDADE.test(v))) throw recusa(`quantidade inválida em ${bloco}.${k}`, 400);
          const antes = String(recursos[bloco]?.[k] ?? "");
          if (antes === v) continue;
          recursos[bloco] ??= {};
          if (v === "") delete recursos[bloco][k];
          else recursos[bloco][k] = v;
          permitidos.push([...c.caminho, "resources", bloco, k]);
          (inverso[bloco] ??= {})[k] = antes;
        }
      }
      if (!permitidos.length) throw recusa("nada muda", 400);
      ops.push({ op: "add", path: `${c.base}/resources`, value: recursos });
      return { ops, permitidos, inverso, parar: false };
    }
    case "configmap":
    case "secret": {
      const chaves = objeto(p.chaves) ? Object.entries(p.chaves) : [];
      if (chaves.length < 1 || chaves.length > 20) throw recusa("chaves inválidas", 400);
      const ops: Op[] = [];
      const volta: Obj = {};
      let reversivel = acao === "configmap";
      for (const [k, v] of chaves) {
        if (!CHAVE.test(k) || typeof v !== "string" || Buffer.byteLength(v) > MAX_VALOR) throw recusa("chave ou valor inválido", 400);
        if (!Object.prototype.hasOwnProperty.call(obj.data ?? {}, k)) throw recusa(`a chave ${k} não existe (não é criada nem removida)`, 404);
        if (acao === "configmap") {
          const antes = String(obj.data[k]);
          if (antes === v) throw recusa(`a chave ${k} já tem esse valor`, 400);
          if (voltouMascarado(v, antes)) throw recusa(`digite o valor completo de ${k} (o texto mascarado não vale)`, 400);
          if (mascarar(antes) !== antes || sensivel(k, antes)) reversivel = false;
          volta[k] = antes;
        }
        // Secret: não compara com o valor atual (responder "já é esse valor" deixaria adivinhar o segredo)
        ops.push({ op: "replace", path: `/data/${esc(k)}`, value: acao === "secret" ? Buffer.from(v, "utf8").toString("base64") : v });
      }
      return { ops, permitidos: chaves.map(([k]) => ["data", k]), inverso: reversivel ? { acao, chaves: volta } : null, parar: false };
    }
    default:
      throw recusa("ação fora da lista");
  }
}

// ---------- diff ----------

/** Diff de linhas (maior subsequência comum) com 3 linhas de contexto. */
export function diffLinhas(antes: string[], depois: string[], cabecalho: string, contexto = 3): Linha[] {
  if (antes.length > MAX_LINHAS || depois.length > MAX_LINHAS) throw new ErroEscrita(413, "recurso grande demais para mostrar o diff");
  const n = antes.length, m = depois.length;
  const lcs = Array.from({ length: n + 1 }, () => new Uint16Array(m + 1));
  for (let i = n - 1; i >= 0; i--)
    for (let j = m - 1; j >= 0; j--) lcs[i][j] = antes[i] === depois[j] ? lcs[i + 1][j + 1] + 1 : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
  const todas: Linha[] = [];
  let i = 0, j = 0;
  while (i < n || j < m) {
    if (i < n && j < m && antes[i] === depois[j]) { todas.push({ t: "=", x: antes[i], n: i + 1, d: j + 1 }); i++; j++; }
    else if (i < n && (j >= m || lcs[i + 1][j] >= lcs[i][j + 1])) { todas.push({ t: "-", x: antes[i], n: i + 1 }); i++; }
    else { todas.push({ t: "+", x: depois[j], d: j + 1 }); j++; }
  }
  const mostrar = todas.map(() => false);
  todas.forEach((l, k) => {
    if (l.t !== "=") for (let x = Math.max(0, k - contexto); x <= Math.min(todas.length - 1, k + contexto); x++) mostrar[x] = true;
  });
  const out: Linha[] = [];
  todas.forEach((l, k) => {
    if (!mostrar[k]) return;
    if (k === 0 || !mostrar[k - 1]) out.push({ t: "@", x: cabecalho });
    out.push(l);
  });
  return out;
}

function alvoNo(o: any, p: string[]): { pai: any; k: string | number } | null {
  let pai = o;
  for (let i = 0; i < p.length; i++) {
    const s = p[i];
    const k: string | number = s.startsWith("name=") && Array.isArray(pai) ? pai.findIndex((x) => x?.name === s.slice(5)) : s;
    if (pai == null || k === -1) return null;
    if (i === p.length - 1) return { pai, k };
    pai = pai[k];
  }
  return null;
}

/** Máscara para exibir. Se um valor mudou mas a máscara esconderia a mudança, marca "valor atual" e "valor novo". */
function paraExibir(tipo: string, antes: Obj, depois: Obj, mudados: string[][]): [unknown, unknown] {
  const mascara = (o: Obj) => {
    if (tipo === "configmaps") return { data: (mascararConfigMap(o) as Obj).data ?? {} };
    const spec = mascararObjeto(o.spec) as Obj;
    for (const c of [...(spec?.template?.spec?.initContainers ?? []), ...(spec?.template?.spec?.containers ?? [])]) {
      for (const k of ["command", "args"]) if (Array.isArray(c[k])) c[k] = c[k].map((v: unknown) => mascarar(String(v)));
    }
    return { spec };
  };
  const a = mascara(antes) as Obj, b = mascara(depois) as Obj;
  for (const p of mudados) {
    const x = alvoNo(a, p), y = alvoNo(b, p);
    if (!x || !y) continue;
    const va = x.pai[x.k], vb = y.pai[y.k];
    if (typeof va === "string" && va === vb) {
      x.pai[x.k] = `${va} (valor atual, oculto)`;
      y.pai[y.k] = `${vb} (valor novo, oculto)`;
    }
  }
  return [a, b];
}

const texto = (o: unknown) => stringify(o, { lineWidth: 0 }).replace(/\n$/, "").split("\n");

/** Secret: só nomes de chave, "••••" e tamanhos. O valor não entra em lugar nenhum. */
function diffSecret(obj: Obj, novo: Obj, pedidas: string[]): Linha[] {
  const tam = (b64: unknown) => `${Buffer.from(String(b64), "base64").length} B`;
  const out: Linha[] = [{ t: "@", x: "data" }];
  let n = 0;
  for (const k of Object.keys(obj.data ?? {}).sort()) {
    n++;
    if (pedidas.includes(k)) {
      out.push({ t: "-", x: `  ${k}: ${OCULTO}`, n, extra: tam(obj.data[k]) });
      out.push({ t: "+", x: `  ${k}: ${OCULTO}`, d: n, extra: tam(novo.data[k]) });
    } else out.push({ t: "=", x: `  ${k}: ${OCULTO}`, n, d: n, extra: tam(obj.data[k]) });
  }
  return out;
}

// ---------- preparar e aplicar ----------

interface Montado extends Preparado {
  ops: Op[];
  path: string;
  tipo: string;
}

/** 409 no cluster = o recurso mudou. A mensagem do cluster não é repassada (poderia citar o valor enviado). */
function falhaDoPatch(r: KubeResp, etapa: string): ErroEscrita {
  if (r.status === 409) return new ErroEscrita(409, "o recurso mudou no cluster (conflito)");
  if (r.status === 403) return new ErroEscrita(403, `o cluster negou a escrita: confira o Role de escrita no namespace (${etapa})`);
  return new ErroEscrita(r.status === 422 || r.status === 400 ? 422 : 502, `${etapa} recusado pelo cluster (${r.status})`);
}

async function montar(ctx: Contexto, ped: Pedido, rvEsperado?: string): Promise<Montado> {
  if (!ctx.kube.patch) throw recusa("a Ponte está em modo somente leitura (READ_ONLY=true)");
  const acao = String(ped.params?.acao);
  const tipo = ACOES[acao].tipo;
  const path = caminho(tipo, ped.namespace, ped.nome);
  const obj = await lerJson(ctx.kube, path);
  const rv = String(obj.metadata?.resourceVersion ?? "");
  if (!rv) throw new ErroEscrita(502, "recurso sem resourceVersion");
  if (rvEsperado !== undefined && rv !== rvEsperado) throw new ErroEscrita(409, "o recurso mudou desde a proposta (conflito)");
  const plano = await planejar(ctx, ped, obj);
  // com o resourceVersion no patch, o servidor recusa (409) se alguém mexeu no meio do caminho
  const ops: Op[] = [{ op: "replace", path: "/metadata/resourceVersion", value: rv }, ...plano.ops];
  const esperado = aplicarPatch(obj, ops);

  const conferir = (depois: Obj) => {
    const fora = caminhosMudados(comparavel(obj), comparavel(depois)).filter((c) => !plano.permitidos.some((p) => sob(c, p)));
    if (fora.length) throw recusa(`a mudança alteraria mais do que o pedido (${fora.slice(0, 3).map(legivel).join(", ")})`);
  };
  conferir(esperado);
  const seco = await ctx.kube.patch(path, ops, { dryRun: true, maxBytes: MAX_OBJETO, timeoutMs: 10_000 });
  if (seco.status !== 200 || seco.truncated) throw falhaDoPatch(seco, "dry-run");
  const resultado = JSON.parse(seco.body) as Obj;
  conferir(resultado);
  // o servidor também não pode ter trocado o valor pedido (ex.: webhook). Só resources muda de forma ("1000m" vira "1").
  const trocado = caminhosMudados(comparavel(esperado), comparavel(resultado)).filter((c) => !c.includes("resources"));
  if (trocado.length) throw recusa(`o servidor alteraria o que foi pedido (${trocado.slice(0, 3).map(legivel).join(", ")})`);

  const mudados = caminhosMudados(comparavel(obj), comparavel(resultado));
  let linhas: Linha[];
  if (tipo === "secrets") {
    linhas = diffSecret(obj, resultado, plano.permitidos.map((p) => p[1]));
  } else {
    const [a, b] = paraExibir(tipo, obj, resultado, mudados);
    linhas = diffLinhas(texto(a), texto(b), plano.permitidos.length === 1 ? legivel(plano.permitidos[0]) : tipo === "configmaps" ? "data" : "spec");
    if (!linhas.length) throw recusa("nada muda", 400);
  }
  const hash = createHmac("sha256", ctx.chave).update(JSON.stringify([acao, ped.namespace, ped.nome, rv, ops, linhas])).digest("hex");
  return {
    resourceVersion: rv, hash, linhas, inverso: plano.inverso, parar: plano.parar, ops, path, tipo,
    caminhos: (tipo === "secrets" ? plano.permitidos : mudados).map(legivel).slice(0, 50),
  };
}

export async function preparar(ctx: Contexto, ped: Pedido): Promise<Preparado> {
  const { ops: _ops, path: _path, tipo: _tipo, ...publico } = await montar(ctx, ped);
  return publico;
}

/** Remonta a partir do cluster como está agora e só aplica se o hash e o resourceVersion forem os aprovados. */
export async function aplicar(ctx: Contexto, ped: Pedido): Promise<Aplicado> {
  const aprovado = String(ped.params?.hash ?? "");
  const rv = String(ped.params?.resourceVersion ?? "");
  const proposta = Number(ped.params?.proposta);
  if (!/^[0-9a-f]{64}$/.test(aprovado) || !rv || !Number.isInteger(proposta)) throw recusa("aplicação sem aprovação válida", 400);
  const m = await montar(ctx, ped, rv);
  if (!timingSafeEqual(Buffer.from(m.hash), Buffer.from(aprovado))) throw recusa("o diff não é o que foi aprovado: refaça a proposta", 409);
  const r = await ctx.kube.patch!(m.path, m.ops, { maxBytes: MAX_OBJETO, timeoutMs: 10_000 });
  if (r.status !== 200) throw falhaDoPatch(r, "patch");
  let geracao = 0;
  try { geracao = Number(JSON.parse(r.body).metadata?.generation ?? 0); } catch { /* resposta cortada: o patch foi aplicado */ }
  return { proposta, namespace: ped.namespace!, nome: ped.nome!, geracao, acompanhar: m.tipo === "deployments", hash: m.hash };
}

// ---------- rollout ----------

export interface Rollout { estado: "concluido" | "falhou"; detalhe: string }

/** Acompanha até concluir ou falhar. Não há rollback automático. */
export async function acompanharRollout(kube: KubeApi, ns: string, nome: string, geracao: number, o: {
  intervaloMs?: number; limiteMs?: number; dormir?: (ms: number) => Promise<void>; agora?: () => number;
} = {}): Promise<Rollout> {
  const dormir = o.dormir ?? ((ms: number) => new Promise<void>((ok) => setTimeout(ok, ms)));
  const agora = o.agora ?? Date.now;
  const fim = agora() + (o.limiteMs ?? 10 * 60_000);
  let ultimo = "sem leitura do Deployment";
  while (agora() < fim) {
    await dormir(o.intervaloMs ?? 3000);
    let d: Obj;
    try { d = await lerJson(kube, caminho("deployments", ns, nome)); } catch { continue; }
    const st = d.status ?? {};
    if ((st.observedGeneration ?? 0) < geracao) continue;
    if (d.spec?.paused) return { estado: "concluido", detalhe: "aplicado; o rollout está pausado" };
    const quer = d.spec?.replicas ?? 1;
    const parou = (st.conditions ?? []).find((c: Obj) => c.type === "Progressing" && c.status === "False");
    if (parou) return { estado: "falhou", detalhe: String(parou.reason ?? "o rollout não progrediu").slice(0, 100) };
    ultimo = `${st.availableReplicas ?? 0}/${quer} disponíveis`;
    if ((st.updatedReplicas ?? 0) === quer && (st.replicas ?? 0) === quer && (st.availableReplicas ?? 0) === quer) {
      return { estado: "concluido", detalhe: `${quer}/${quer} réplicas atualizadas` };
    }
  }
  return { estado: "falhou", detalhe: `tempo esgotado (${ultimo})` };
}
