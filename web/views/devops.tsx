"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { api, fmt } from "@/lib/api";
import { toYaml } from "@/lib/yaml";
import { useShareContext } from "@/lib/workspace";
import { Badge, Button, Card, Empty, Field, Notice, inputCls, useAction } from "@/components/ui";

/**
 * Módulo DevOps, fase 1 (REGRAS.md 24): clusters Kubernetes lidos por uma Ponte que conecta de dentro da rede do cluster.
 * Somente leitura. Só o admin vê. Nada de HTML cru: tudo é texto do React.
 */

type Estado = "conectada" | "offline" | "aguardando";
type Ponte = { estado: Estado; pingMs: number | null; visto: string | null };
type Cluster = {
  id: number; nome: string; ambiente: string; descricao: string; namespaces: string[]; tipos: string[]; ips: string[]; padrao: boolean;
  tokenAtivo: boolean; revogado: boolean; tokenFim: string | null; ponte: Ponte; nos?: { prontos: number; total: number }; pods?: number; alertas?: number; temDados: boolean;
};
type Item = Record<string, string | number | boolean | null>;
type Lista = { itens: Item[]; total: number; filtrados: number; atualizadoEm: string | null; ponte: Ponte };
type Alerta = { nome: string; namespace: string; alerta: string; reinicios: number };
type Visao = {
  ponte: Ponte; nos: { prontos: number; total: number }; pods: number; podsPorEstado: Record<string, number>; alertas: number; alertasLista: Alerta[];
  eventosRecentes: Item[]; deployments: number; namespaces: number; temDados: boolean;
};
type Obj = Record<string, any>;
type Secao = "visao" | "nodes" | "pods" | "deployments" | "events" | "namespaces";
type Tela = { v: "lista" } | { v: "novo" } | { v: "editar"; id: number } | { v: "cluster"; id: number };

const AMBIENTES = ["prod", "hml", "dev", "outro"] as const;
const TIPOS: { id: string; rotulo: string }[] = [
  { id: "nodes", rotulo: "Nós" }, { id: "pods", rotulo: "Pods (e logs)" }, { id: "deployments", rotulo: "Deployments" },
  { id: "events", rotulo: "Eventos" }, { id: "namespaces", rotulo: "Namespaces" },
];
const ROTULO: Record<string, string> = { nodes: "Nó", pods: "Pod", deployments: "Deployment", events: "Evento", namespaces: "Namespace" };
const ESTADOS: Record<string, string[]> = {
  pods: ["Rodando", "Pendente", "CrashLoop", "ErroImagem", "Falhou", "Concluído", "Terminando"],
  deployments: ["OK", "Parcial", "Indisponível", "Parado"],
  nodes: ["Pronto", "Não pronto"],
  events: ["Warning", "Normal"],
  namespaces: ["Ativo", "Terminando"],
};

const iniciais = (n: string) => n.split(/\s+/).filter(Boolean).slice(0, 2).map((p) => p[0]).join("").toUpperCase() || "?";
function tom(estado: unknown): string {
  const e = String(estado ?? "");
  if (["Rodando", "OK", "Pronto", "Ativo", "Normal", "Concluído"].includes(e)) return "text-accent";
  if (["CrashLoop", "ErroImagem", "Falhou", "Indisponível", "Não pronto", "Warning"].includes(e)) return "text-danger";
  if (["Pendente", "Parcial", "Terminando", "Parado"].includes(e)) return "text-warn";
  return "text-muted";
}
function idade(iso: unknown): string {
  if (typeof iso !== "string" || !iso) return "—";
  const s = Math.max(0, (Date.now() - Date.parse(iso)) / 1000);
  if (s < 90) return `${Math.round(s)} s`;
  if (s < 5400) return `${Math.round(s / 60)} min`;
  if (s < 129600) return `${Math.round(s / 3600)} h`;
  return `${Math.round(s / 86400)} d`;
}
function vistoHa(iso: string | null): string {
  const a = idade(iso);
  return a === "—" ? "" : `há ${a}`;
}
const g = (o: Obj | null | undefined, caminho: string): any => caminho.split(".").reduce<any>((a, k) => (a == null ? undefined : a[k]), o);
const curto = (s: unknown, n = 60) => { const t = String(s ?? ""); return t.length > n ? "…" + t.slice(-n + 1) : t; };

/** Repete uma consulta barata enquanto a aba está visível. */
function useRepetir(fn: () => void, ms: number, ativo = true) {
  const ref = useRef(fn);
  ref.current = fn;
  useEffect(() => {
    if (!ativo) return;
    const t = window.setInterval(() => { if (!document.hidden) ref.current(); }, ms);
    return () => window.clearInterval(t);
  }, [ms, ativo]);
}

function PonteEstado({ p, curtoTxt }: { p: Ponte; curtoTxt?: boolean }) {
  if (p.estado === "conectada") return <span className="font-mono text-[11px] text-accent">● Ponte conectada{p.pingMs != null ? ` · ${curtoTxt ? "" : "ping "}${p.pingMs} ms` : ""}</span>;
  if (p.estado === "offline") return <span className="font-mono text-[11px] text-faint">● Ponte offline{p.visto ? ` · última conexão ${vistoHa(p.visto)}` : ""}</span>;
  return <span className="font-mono text-[11px] text-warn">● Aguardando a Ponte conectar</span>;
}

// ================================================================== raiz

export function DevopsView() {
  const [tela, setTela] = useState<Tela>({ v: "lista" });
  if (tela.v === "lista") return <Clusters onNovo={() => setTela({ v: "novo" })} onAbrir={(c) => setTela(c.ponte.estado === "aguardando" ? { v: "editar", id: c.id } : { v: "cluster", id: c.id })} onLigar={(c) => setTela({ v: "editar", id: c.id })} />;
  if (tela.v === "novo") return <ClusterForm onVoltar={() => setTela({ v: "lista" })} onAbrir={(id) => setTela({ v: "cluster", id })} />;
  if (tela.v === "editar") return <ClusterForm id={tela.id} onVoltar={() => setTela({ v: "lista" })} onAbrir={(id) => setTela({ v: "cluster", id })} />;
  return <Lens id={tela.id} onLista={() => setTela({ v: "lista" })} onTrocar={(id) => setTela({ v: "cluster", id })} onNovo={() => setTela({ v: "novo" })} onConfig={() => setTela({ v: "editar", id: tela.id })} />;
}

// ================================================================== seleção de cluster

function Clusters({ onNovo, onAbrir, onLigar }: { onNovo: () => void; onAbrir: (c: Cluster) => void; onLigar: (c: Cluster) => void }) {
  const [lista, setLista] = useState<Cluster[] | null>(null);
  const [erro, setErro] = useState("");
  const ler = useCallback(() => api<Cluster[]>("devops/clusters").then((l) => { setLista(l); setErro(""); }).catch((e) => setErro((e as Error).message)), []);
  useEffect(() => { ler(); }, [ler]);
  useRepetir(ler, 5000);
  return (
    <div>
      <h1 className="font-display text-2xl font-semibold">Clusters</h1>
      <p className="mb-4 mt-1 text-sm text-muted">Escolha um cluster. Cada cluster tem a sua própria Ponte (conexão de saída: o Geomis nunca se conecta ao cluster).</p>
      <Notice msg={erro ? { kind: "err", text: erro } : null} />
      <div className="grid grid-cols-[repeat(auto-fill,minmax(280px,1fr))] gap-4">
        {(lista ?? []).map((c) => {
          const off = c.ponte.estado !== "conectada";
          return (
            <div key={c.id} className={`flex flex-col gap-3 rounded-2xl border border-line bg-raised p-4 ${off ? "opacity-80" : ""}`}>
              <div className="flex items-center gap-3">
                <div className={`flex h-11 w-11 shrink-0 items-center justify-center rounded-xl bg-accent-soft font-bold ${off ? "text-faint" : "text-accent"}`}>{iniciais(c.nome)}</div>
                <div className="min-w-0 flex-1">
                  <b className="block truncate">{c.nome}</b>
                  <span className="block truncate font-mono text-[11px] text-faint">{c.descricao || "k3s"}{c.padrao ? " · padrão do chat" : ""}</span>
                </div>
                <Badge tone={c.ambiente === "prod" ? "accent" : "neutral"}>{c.ambiente}</Badge>
              </div>
              <PonteEstado p={c.ponte} />
              <div className="grid grid-cols-3 gap-2">
                {[
                  { v: c.ponte.estado === "conectada" && c.nos ? `${c.nos.prontos} / ${c.nos.total}` : "—", r: "nós" },
                  { v: c.ponte.estado === "conectada" && c.pods != null ? String(c.pods) : "—", r: "pods" },
                  { v: c.ponte.estado === "conectada" && c.alertas != null ? String(c.alertas) : "—", r: "alertas", warn: (c.alertas ?? 0) > 0 },
                ].map((m) => (
                  <div key={m.r} className="rounded-lg border border-line bg-panel p-2.5">
                    <b className={`block font-display text-lg ${m.warn ? "text-warn" : ""}`}>{m.v}</b>
                    <span className="text-[11px] text-muted">{m.r}</span>
                  </div>
                ))}
              </div>
              <div className="flex items-center justify-between font-mono text-[11px] text-faint">
                <span>{c.ponte.estado === "conectada" ? `visto ${vistoHa(c.ponte.visto) || "agora"}` : c.ponte.estado === "offline" ? "sem dados ao vivo" : "ainda não conectou"}</span>
                {c.ponte.estado === "conectada"
                  ? <button className="text-accent hover:underline" onClick={() => onAbrir(c)}>Abrir →</button>
                  : <span className="flex gap-3">
                      {c.ponte.estado === "offline" && <button className="text-accent hover:underline" onClick={() => onAbrir(c)}>Abrir</button>}
                      <button className="text-accent hover:underline" onClick={() => onLigar(c)}>Ver como ligar →</button>
                    </span>}
              </div>
            </div>
          );
        })}
        <button onClick={onNovo} className="flex min-h-[200px] items-center justify-center rounded-2xl border-[1.5px] border-dashed border-line text-muted transition hover:border-accent hover:text-accent">
          + Cadastrar cluster
        </button>
      </div>
      {lista && lista.length === 0 && <div className="mt-4"><Empty>Nenhum cluster ainda. Cadastre o primeiro para gerar o token da Ponte.</Empty></div>}
    </div>
  );
}

// ================================================================== cadastro / ligar a Ponte

type Auditoria = { quem: string; origem: string; acao: string; detalhe: string; em: string };
const ACAO: Record<string, string> = {
  cluster_criado: "Cluster cadastrado", cluster_editado: "Cluster editado", token_regenerado: "Token gerado de novo", token_revogado: "Token revogado",
  cluster_padrao: "Cluster padrão do chat alterado", ponte_conectou: "Ponte conectou", ponte_recusou: "Ponte recusou um pedido",
  logs_pod: "Logs de pod lidos", ver_pods: "Pod consultado", ver_nodes: "Nó consultado", ver_deployments: "Deployment consultado", ver_events: "Evento consultado", ver_namespaces: "Namespace consultado",
};

function ClusterForm({ id, onVoltar, onAbrir }: { id?: number; onVoltar: () => void; onAbrir: (id: number) => void }) {
  const [cluster, setCluster] = useState<Cluster | null>(null);
  const [token, setToken] = useState<string | null>(null);
  const [copiado, setCopiado] = useState(false);
  const [nome, setNome] = useState("");
  const [ambiente, setAmbiente] = useState<string>("prod");
  const [descricao, setDescricao] = useState("");
  const [ns, setNs] = useState("");
  const [ips, setIps] = useState("");
  const [tipos, setTipos] = useState<string[]>(TIPOS.map((t) => t.id));
  const [audit, setAudit] = useState<Auditoria[]>([]);
  const { busy, msg, setMsg, run } = useAction();

  const carregar = useCallback((c: Cluster) => {
    setCluster(c); setNome(c.nome); setAmbiente(c.ambiente); setDescricao(c.descricao);
    setNs(c.namespaces.join(", ")); setIps(c.ips.join(", ")); setTipos(c.tipos);
  }, []);
  useEffect(() => { if (id != null) api<Cluster>(`devops/clusters/${id}`).then(carregar).catch((e) => setMsg({ kind: "err", text: (e as Error).message })); }, [id, carregar, setMsg]);
  const lerAudit = useCallback(() => { if (cluster) api<Auditoria[]>(`devops/clusters/${cluster.id}/auditoria`).then(setAudit).catch(() => {}); }, [cluster]);
  useEffect(() => { lerAudit(); }, [lerAudit]);
  // "Aguardando a Ponte conectar…" atualiza sozinho
  useRepetir(() => { if (cluster) api<Cluster>(`devops/clusters/${cluster.id}`).then((c) => setCluster((a) => (a ? { ...a, ponte: c.ponte, tokenAtivo: c.tokenAtivo, revogado: c.revogado, tokenFim: c.tokenFim, padrao: c.padrao } : c))).catch(() => {}); }, 3000, !!cluster);

  const corpo = () => ({
    nome, ambiente, descricao,
    namespaces: ns.split(",").map((s) => s.trim()).filter(Boolean),
    tipos, ips: ips.split(",").map((s) => s.trim()).filter(Boolean),
  });
  const salvar = () => run(async () => {
    if (cluster) {
      carregar(await api<Cluster>(`devops/clusters/${cluster.id}`, { method: "PUT", body: JSON.stringify(corpo()) }));
    } else {
      const r = await api<{ cluster: Cluster; token: string }>("devops/clusters", { method: "POST", body: JSON.stringify(corpo()) });
      carregar(r.cluster); setToken(r.token);
    }
    lerAudit();
  }, cluster ? "Dados salvos. A Ponte recebe a nova lista na próxima verificação." : "Cluster cadastrado. Copie o token agora: ele não aparece de novo.");
  const regenerar = () => {
    if (!cluster || !window.confirm("Gerar um token novo? O atual deixa de valer na hora e a Ponte precisa ser reiniciada com o novo.")) return;
    run(async () => { const r = await api<{ cluster: Cluster; token: string }>(`devops/clusters/${cluster.id}/token`, { method: "POST" }); setCluster(r.cluster); setToken(r.token); lerAudit(); }, "Token novo gerado. Copie agora: ele não aparece de novo.");
  };
  const revogar = () => {
    if (!cluster || !window.confirm("Revogar o token? A Ponte deste cluster é desconectada e não volta até você gerar outro.")) return;
    run(async () => { setCluster(await api<Cluster>(`devops/clusters/${cluster.id}/revogar`, { method: "POST" })); setToken(null); lerAudit(); }, "Token revogado.");
  };
  const remover = () => {
    if (!cluster || !window.confirm(`Remover o cluster "${cluster.nome}" do Geomis? (Nada muda no cluster em si.)`)) return;
    run(async () => { await api(`devops/clusters/${cluster.id}`, { method: "DELETE" }); onVoltar(); });
  };
  const padrao = () => cluster && run(async () => { await api(`devops/clusters/${cluster.id}/padrao`, { method: "PUT", body: JSON.stringify({ padrao: !cluster.padrao }) }); setCluster({ ...cluster, padrao: !cluster.padrao }); });
  async function copiar() {
    if (!token) return;
    try { await navigator.clipboard.writeText(token); setCopiado(true); window.setTimeout(() => setCopiado(false), 2000); } catch { setMsg({ kind: "err", text: "Não consegui copiar. Selecione o token e copie à mão." }); }
  }
  const conectada = cluster?.ponte.estado === "conectada";
  const origem = typeof window === "undefined" ? "https://seu-geomis" : window.location.origin;

  return (
    <div>
      <button onClick={onVoltar} className="mb-2 text-xs text-muted hover:text-accent">← Clusters</button>
      <h1 className="font-display text-2xl font-semibold">{cluster ? cluster.nome : "Cadastrar cluster"}</h1>
      <p className="mb-4 mt-1 text-sm text-muted">{cluster ? "Dados do cluster e como ligar a Ponte." : "Gera o token da Ponte deste cluster."}</p>
      <div className="mb-3"><Notice msg={msg} onClose={() => setMsg(null)} /></div>
      <div className="grid gap-4 lg:grid-cols-[1fr_1.2fr]">
        <Card title="1 · Dados do cluster">
          <div className="space-y-3">
            <Field label="Nome"><input className={inputCls} value={nome} maxLength={60} onChange={(e) => setNome(e.target.value)} placeholder="Geomis Technologies" /></Field>
            <Field label="Ambiente">
              <select className={inputCls} value={ambiente} onChange={(e) => setAmbiente(e.target.value)}>{AMBIENTES.map((a) => <option key={a}>{a}</option>)}</select>
            </Field>
            <Field label="Descrição (opcional)"><input className={inputCls} value={descricao} maxLength={300} onChange={(e) => setDescricao(e.target.value)} placeholder="k3s da VPS · apps do Geomis" /></Field>
            <Field label="Namespaces que o Geomis pode ler" hint="Separe por vírgula. Vazio = todos (kube-system e outros de sistema ficam fora até você incluí-los aqui).">
              <input className={inputCls} value={ns} onChange={(e) => setNs(e.target.value)} placeholder="todos" />
            </Field>
            <div>
              <span className="mb-1 block text-xs font-medium text-muted">O que a Ponte pode ler (fase 1: somente leitura)</span>
              {TIPOS.map((t) => (
                <label key={t.id} className="flex items-center justify-between border-t border-line py-1.5 text-sm text-muted">
                  <span>{t.rotulo}</span>
                  <input type="checkbox" checked={tipos.includes(t.id)} onChange={(e) => setTipos(e.target.checked ? [...tipos, t.id] : tipos.filter((x) => x !== t.id))} />
                </label>
              ))}
              <div className="flex items-center justify-between border-t border-line py-1.5 text-sm text-muted"><span>Secrets</span><b className="font-mono text-xs text-ink">fora da fase 1</b></div>
            </div>
            <Field label="IPs de origem da Ponte (opcional)" hint="Separe por vírgula. Vazio = qualquer origem. Com IPs, só eles conectam.">
              <input className={inputCls} value={ips} onChange={(e) => setIps(e.target.value)} placeholder="203.0.113.10" />
            </Field>
            <Button onClick={salvar} disabled={busy || !nome.trim() || tipos.length === 0}>{cluster ? "Salvar" : "Cadastrar e gerar o token"}</Button>
          </div>
        </Card>

        <Card title="2 · Ligar a Ponte">
          {!cluster ? <p className="text-sm text-muted">Cadastre o cluster para gerar o token. Ele vale só para este cluster e pode ser revogado sem afetar os outros.</p> : (
            <div className="space-y-3 text-sm">
              <div>
                <b>Token deste cluster</b>
                <p className="text-xs text-muted">Aparece uma vez; vale só para este cluster e pode ser revogado sem afetar os outros.</p>
                {token ? (
                  <div className="mt-2 flex items-center gap-2 rounded-lg border border-accent bg-ground px-3 py-2">
                    <code className="min-w-0 flex-1 break-all font-mono text-xs">{token}</code>
                    <Button size="sm" variant="outline" onClick={copiar}>{copiado ? "Copiado" : "Copiar"}</Button>
                  </div>
                ) : (
                  <div className="mt-2 rounded-lg border border-line bg-ground px-3 py-2 font-mono text-xs text-muted">
                    {cluster.tokenAtivo ? `geo_pt_••••••••••••••••••••${cluster.tokenFim ?? ""}` : cluster.revogado ? "Token revogado" : "Sem token"}
                  </div>
                )}
                <div className="mt-2 flex flex-wrap gap-2">
                  <Button size="sm" variant="outline" onClick={regenerar} disabled={busy}>Gerar token novo</Button>
                  {cluster.tokenAtivo && <Button size="sm" variant="danger" onClick={revogar} disabled={busy}>Revogar token</Button>}
                </div>
              </div>
              <div>
                <b>No servidor que alcança o cluster</b>
                <pre className="thin-scroll mt-1 overflow-auto rounded-lg bg-ground p-3 font-mono text-xs leading-6">{`git clone <repo> && cd geomis-agent/ponte-k8s
cp .env.example .env   # GEOMIS_URL=${origem}
                       # GEOMIS_TOKEN=<o token acima>
docker compose up -d --build`}</pre>
              </div>
              <div>
                <b>Kubeconfig só de leitura</b>
                <p className="text-xs text-muted">Service account somente leitura (arquivo <code>ponte-k8s/k8s/service-account-readonly.yaml</code>), montada em /kube/config. Nunca o admin do k3s. Kubeconfig e token não passam pelo chat.</p>
              </div>
              {conectada
                ? <div className="rounded-lg bg-[color-mix(in_srgb,var(--color-ok)_15%,transparent)] px-3 py-2 text-xs text-ok">Ponte conectada{cluster.ponte.pingMs != null ? ` · ping ${cluster.ponte.pingMs} ms` : ""}. <button className="underline" onClick={() => onAbrir(cluster.id)}>Abrir o cluster →</button></div>
                : cluster.tokenAtivo
                  ? <div className="rounded-lg bg-[color-mix(in_srgb,var(--color-warn)_15%,transparent)] px-3 py-2 text-xs text-warn">
                      {cluster.ponte.estado === "offline" ? `Ponte offline${cluster.ponte.visto ? ` · última conexão ${vistoHa(cluster.ponte.visto)}` : ""}. Aguardando a Ponte conectar…` : "Aguardando a Ponte conectar…"} (atualiza sozinho)
                    </div>
                  : <div className="rounded-lg bg-raised px-3 py-2 text-xs text-muted">Sem token ativo: gere um token novo para ligar a Ponte.</div>}
              <label className="flex items-center gap-2 text-xs text-muted"><input type="checkbox" checked={cluster.padrao} onChange={padrao} /> Cluster padrão do chat (usado quando você não diz qual; sem padrão e com vários clusters o agente pergunta)</label>
              <div><Button size="sm" variant="danger" onClick={remover} disabled={busy}>Remover cluster do Geomis</Button></div>
            </div>
          )}
        </Card>
      </div>
      {cluster && (
        <div className="mt-4">
          <Card title="Auditoria deste cluster">
            {audit.length === 0 ? <p className="text-sm text-faint">Nada registrado ainda.</p> : (
              <ul className="divide-y divide-line text-xs">
                {audit.map((a, i) => (
                  <li key={i} className="flex flex-wrap items-center gap-x-3 gap-y-0.5 py-1.5">
                    <span className="font-mono text-faint">{fmt(a.em)}</span>
                    <span>{ACAO[a.acao] ?? a.acao}</span>
                    {a.detalhe && <span className="font-mono text-muted">{a.detalhe}</span>}
                    <span className="ml-auto text-faint">{a.quem} · {a.origem}</span>
                  </li>
                ))}
              </ul>
            )}
          </Card>
        </div>
      )}
    </div>
  );
}

// ================================================================== dentro do cluster (layout Lens)

const MENU: { grupo: string; itens: { id: Secao | string; rotulo: string; soon?: boolean }[] }[] = [
  { grupo: "", itens: [{ id: "visao", rotulo: "Visão geral" }, { id: "nodes", rotulo: "Nós" }] },
  { grupo: "Cargas de trabalho", itens: [{ id: "pods", rotulo: "Pods" }, { id: "deployments", rotulo: "Deployments" }, { id: "sts", rotulo: "StatefulSets", soon: true }, { id: "jobs", rotulo: "Jobs e CronJobs", soon: true }] },
  { grupo: "Cluster", itens: [{ id: "events", rotulo: "Eventos" }, { id: "namespaces", rotulo: "Namespaces" }] },
  { grupo: "Em breve", itens: [{ id: "cfg", rotulo: "ConfigMaps e Secrets", soon: true }, { id: "rede", rotulo: "Rede e armazenamento", soon: true }] },
];

function Lens({ id, onLista, onTrocar, onNovo, onConfig }: { id: number; onLista: () => void; onTrocar: (id: number) => void; onNovo: () => void; onConfig: () => void }) {
  const [clusters, setClusters] = useState<Cluster[]>([]);
  const [secao, setSecao] = useState<Secao>("visao");
  const [visao, setVisao] = useState<Visao | null>(null);
  const [versao, setVersao] = useState(-1);
  const [tick, setTick] = useState(0);
  const cluster = clusters.find((c) => c.id === id) ?? null;

  const lerClusters = useCallback(() => api<Cluster[]>("devops/clusters").then(setClusters).catch(() => {}), []);
  useEffect(() => { lerClusters(); }, [lerClusters, tick]);
  useEffect(() => { setVisao(null); setSecao("visao"); setVersao(-1); }, [id]);
  useEffect(() => { api<Visao>(`devops/clusters/${id}/visao`).then(setVisao).catch(() => {}); }, [id, tick]);
  // atualização ao vivo: consulta leve; só recarrega quando o número da versão muda (a Ponte empurrou algo) ou a Ponte cai/volta
  useRepetir(() => {
    api<{ versao: number; ponte: Ponte }>(`devops/clusters/${id}/versao`).then((r) => {
      setVersao((v) => { if (v !== r.versao) setTick((t) => t + 1); return r.versao; });
    }).catch(() => {});
  }, 3000);

  useShareContext(`DevOps · ${cluster?.nome ?? "cluster"}`, cluster ? `Cluster ${cluster.nome} (${cluster.ambiente}), seção ${secao}. Ponte: ${cluster.ponte.estado}.` : "");
  const ponte = visao?.ponte ?? cluster?.ponte ?? { estado: "aguardando" as Estado, pingMs: null, visto: null };
  const contagem: Record<string, string | undefined> = {
    nodes: visao?.temDados ? String(visao.nos.total) : undefined, pods: visao?.temDados ? String(visao.pods) : undefined,
    deployments: visao?.temDados ? String(visao.deployments) : undefined, namespaces: visao?.temDados ? String(visao.namespaces) : undefined,
  };

  return (
    <div className="flex h-full min-h-[560px] flex-col">
      <div className="mb-3 flex items-center gap-3">
        <button onClick={onLista} className="text-xs text-muted hover:text-accent">← Clusters</button>
        <h1 className="font-display text-xl font-semibold">{cluster?.nome ?? "Cluster"}</h1>
        {cluster && <Badge tone={cluster.ambiente === "prod" ? "accent" : "neutral"}>{cluster.ambiente}</Badge>}
        <PonteEstado p={ponte} />
        <span className="flex-1" />
        <Button size="sm" variant="ghost" onClick={onConfig}>Ponte e token</Button>
      </div>

      {/* Celular: seleção de cluster, visão geral e alertas. As listas completas ficam só no desktop. */}
      <div className="space-y-3 md:hidden">
        <div className="flex gap-2 overflow-x-auto">
          {clusters.map((c) => <button key={c.id} onClick={() => onTrocar(c.id)} className={`shrink-0 rounded-full border px-3 py-1 text-xs ${c.id === id ? "border-accent text-accent" : "border-line text-muted"}`}>{c.nome}</button>)}
        </div>
        <VisaoGeralTela visao={visao} ponte={ponte} />
        <p className="font-mono text-[11px] text-faint">No celular: seleção de cluster, visão geral e alertas. Listas completas ficam no desktop.</p>
      </div>

      <div className="hidden min-h-0 flex-1 overflow-hidden rounded-xl border border-line bg-panel md:flex">
        <div className="flex w-14 shrink-0 flex-col items-center gap-2.5 border-r border-line bg-ground py-3">
          {clusters.map((c) => (
            <button key={c.id} onClick={() => onTrocar(c.id)} title={c.nome} aria-label={c.nome}
              className={`flex h-9 w-9 items-center justify-center rounded-xl border text-xs font-bold ${c.id === id ? "border-accent bg-accent-soft text-accent" : "border-line bg-raised text-muted"} ${c.ponte.estado !== "conectada" ? "opacity-60" : ""}`}>
              {iniciais(c.nome)}
            </button>
          ))}
          <button onClick={onNovo} title="Cadastrar cluster" aria-label="Cadastrar cluster" className="flex h-9 w-9 items-center justify-center rounded-xl border border-line bg-raised text-muted">+</button>
        </div>
        <nav className="w-48 shrink-0 overflow-y-auto border-r border-line p-2">
          <b className="block px-2.5 pt-1 text-sm">{cluster?.nome}</b>
          <div className="mb-2 px-2.5 pt-1"><PonteEstado p={ponte} curtoTxt /></div>
          {MENU.map((gr) => (
            <div key={gr.grupo || "topo"}>
              {gr.grupo && <h5 className="px-2.5 pb-1 pt-3 text-[10px] font-semibold uppercase tracking-wider text-faint">{gr.grupo}</h5>}
              {gr.itens.map((it) => it.soon
                ? <div key={it.id} aria-disabled="true" title="Em breve" className="flex cursor-not-allowed justify-between rounded-md px-2.5 py-1.5 text-[13px] text-muted opacity-45">{it.rotulo}</div>
                : <button key={it.id} onClick={() => setSecao(it.id as Secao)}
                    className={`flex w-full justify-between rounded-md px-2.5 py-1.5 text-left text-[13px] ${secao === it.id ? "bg-accent-soft text-accent" : "text-muted hover:bg-raised"}`}>
                    {it.rotulo}<i className="not-italic text-faint">{contagem[it.id]}</i>
                  </button>)}
            </div>
          ))}
        </nav>
        <div className="min-w-0 flex-1 overflow-hidden">
          {secao === "visao"
            ? <div className="thin-scroll h-full overflow-y-auto p-4"><VisaoGeralTela visao={visao} ponte={ponte} /></div>
            : <ListaRecurso key={`${id}-${secao}`} clusterId={id} tipo={secao} tick={tick} ponte={ponte} />}
        </div>
      </div>
    </div>
  );
}

function VisaoGeralTela({ visao, ponte }: { visao: Visao | null; ponte: Ponte }) {
  if (ponte.estado !== "conectada" && !visao?.temDados) {
    return <Empty>{ponte.estado === "offline" ? `Ponte offline${ponte.visto ? ` · última conexão ${vistoHa(ponte.visto)}` : ""}. Sem dados ao vivo.` : "Aguardando a Ponte conectar…"}</Empty>;
  }
  if (!visao) return <p className="text-sm text-muted">Carregando…</p>;
  const estados = Object.entries(visao.podsPorEstado);
  return (
    <div className="space-y-4">
      <div className="grid grid-cols-3 gap-2">
        <Metrica v={`${visao.nos.prontos} / ${visao.nos.total}`} r="nós saudáveis" ruim={visao.nos.prontos < visao.nos.total} />
        <Metrica v={String(visao.pods)} r="pods" />
        <Metrica v={String(visao.alertas)} r="alertas" ruim={visao.alertas > 0} />
      </div>
      <Card title="Pods por estado">
        {estados.length === 0 ? <p className="text-sm text-faint">Sem pods.</p> : (
          <div className="flex flex-wrap gap-2">{estados.map(([e, n]) => <span key={e} className={`rounded-md bg-raised px-2 py-1 text-xs ${tom(e)}`}>{e} · {n}</span>)}</div>
        )}
      </Card>
      <Card title="Alertas (CrashLoop, OOMKilled, Pendente)">
        {visao.alertasLista.length === 0 ? <p className="text-sm text-faint">Nenhum alerta.</p> : (
          <ul className="divide-y divide-line text-xs">
            {visao.alertasLista.map((a, i) => (
              <li key={i} className="flex flex-wrap items-center gap-x-3 py-1.5">
                <b className="min-w-0 break-all">{a.nome}</b><span className="text-faint">{a.namespace}</span>
                <span className="text-danger">{a.alerta}</span>{a.reinicios > 0 && <span className="text-muted">{a.reinicios} reinícios</span>}
              </li>
            ))}
          </ul>
        )}
      </Card>
      <Card title="Eventos recentes">
        {visao.eventosRecentes.length === 0 ? <p className="text-sm text-faint">Sem eventos.</p> : (
          <ul className="divide-y divide-line text-xs">
            {visao.eventosRecentes.map((e, i) => (
              <li key={i} className="py-1.5">
                <span className={`mr-2 font-mono ${tom(e.tipo)}`}>{String(e.tipo)}</span><b>{String(e.motivo)}</b>
                <span className="ml-2 text-muted">{String(e.objeto)}{e.namespace ? ` · ${e.namespace}` : ""}</span>
                <span className="ml-2 text-faint">{idade(e.ultima)}</span>
                <div className="break-words text-muted">{curto(e.mensagem, 180)}</div>
              </li>
            ))}
          </ul>
        )}
      </Card>
    </div>
  );
}

function Metrica({ v, r, ruim }: { v: string; r: string; ruim?: boolean }) {
  return <div className="rounded-lg border border-line bg-raised p-3"><b className={`block font-display text-xl ${ruim ? "text-warn" : ""}`}>{v}</b><span className="text-[11px] text-muted">{r}</span></div>;
}

// ---------------------------------------------------------------- lista + detalhe

const COLUNAS: Record<string, { r: string; k: string; fmt?: (v: unknown, i: Item) => string; cls?: boolean }[]> = {
  pods: [{ r: "Nome", k: "nome" }, { r: "Namespace", k: "namespace" }, { r: "Pronto", k: "pronto" }, { r: "Estado", k: "estado", cls: true }, { r: "Reinícios", k: "reinicios" }],
  nodes: [{ r: "Nome", k: "nome" }, { r: "Estado", k: "estado", cls: true }, { r: "Papéis", k: "papeis" }, { r: "Versão", k: "versao" }, { r: "Idade", k: "criado", fmt: (v) => idade(v) }],
  deployments: [{ r: "Nome", k: "nome" }, { r: "Namespace", k: "namespace" }, { r: "Pronto", k: "pronto" }, { r: "Estado", k: "estado", cls: true }, { r: "Atualizados", k: "atualizados" }],
  events: [{ r: "Objeto", k: "objeto" }, { r: "Namespace", k: "namespace" }, { r: "Tipo", k: "tipo", cls: true }, { r: "Motivo", k: "motivo" }, { r: "Quando", k: "ultima", fmt: (v) => idade(v) }],
  namespaces: [{ r: "Nome", k: "nome" }, { r: "Estado", k: "estado", cls: true }, { r: "Idade", k: "criado", fmt: (v) => idade(v) }],
};
const TITULO: Record<string, string> = { pods: "Pods", nodes: "Nós", deployments: "Deployments", events: "Eventos", namespaces: "Namespaces" };

function ListaRecurso({ clusterId, tipo, tick, ponte }: { clusterId: number; tipo: string; tick: number; ponte: Ponte }) {
  const [q, setQ] = useState("");
  const [ns, setNs] = useState("");
  const [estado, setEstado] = useState("");
  const [dados, setDados] = useState<Lista | null>(null);
  const [nsLista, setNsLista] = useState<string[]>([]);
  const [erro, setErro] = useState("");
  const [sel, setSel] = useState<Item | null>(null);
  const cols = COLUNAS[tipo];
  const comNs = tipo !== "nodes" && tipo !== "namespaces";

  useEffect(() => {
    const p = new URLSearchParams();
    if (q.trim()) p.set("q", q.trim());
    if (ns && comNs) p.set("namespace", ns);
    if (estado) p.set("estado", estado);
    const t = window.setTimeout(() => {
      api<Lista>(`devops/clusters/${clusterId}/recursos/${tipo}${p.size ? `?${p}` : ""}`).then((d) => { setDados(d); setErro(""); }).catch((e) => setErro((e as Error).message));
    }, q ? 250 : 0);
    return () => window.clearTimeout(t);
  }, [clusterId, tipo, q, ns, estado, tick, comNs]);
  useEffect(() => {
    if (comNs) api<Lista>(`devops/clusters/${clusterId}/recursos/namespaces`).then((d) => setNsLista(d.itens.map((i) => String(i.nome)))).catch(() => {});
  }, [clusterId, comNs, tick]);

  const alertas = useMemo(() => (dados?.itens ?? []).filter((i) => i.alerta).length, [dados]);
  const grade = { gridTemplateColumns: cols.map((_, i) => (i === 0 ? "minmax(0,1.8fr)" : "minmax(0,1fr)")).join(" ") };

  return (
    <div className="flex h-full">
      <div className="flex min-w-0 flex-1 flex-col">
        <div className="flex flex-wrap items-center gap-2 border-b border-line px-3 py-2.5">
          <b className="font-display text-lg">{TITULO[tipo]}</b>
          <span className="font-mono text-[11px] text-faint">{dados ? `${dados.total}${alertas ? ` · ${alertas} com alerta` : ""}` : ""}</span>
          <span className="flex-1" />
          <input aria-label="Buscar" placeholder="buscar" value={q} onChange={(e) => setQ(e.target.value)} className={`${inputCls} !w-36 !py-1`} />
          {comNs && (
            <select aria-label="Namespace" value={ns} onChange={(e) => setNs(e.target.value)} className={`${inputCls} !w-40 !py-1`}>
              <option value="">namespace: todos</option>{nsLista.map((n) => <option key={n}>{n}</option>)}
            </select>
          )}
          <select aria-label="Estado" value={estado} onChange={(e) => setEstado(e.target.value)} className={`${inputCls} !w-36 !py-1`}>
            <option value="">estado: todos</option>{(ESTADOS[tipo] ?? []).map((n) => <option key={n}>{n}</option>)}
          </select>
        </div>
        <div className="thin-scroll min-h-0 flex-1 overflow-auto">
          {erro && <div className="p-3"><Notice msg={{ kind: "err", text: erro }} /></div>}
          <div className="grid gap-2 px-3.5 py-2 text-[10px] font-semibold uppercase tracking-wider text-faint" style={grade}>{cols.map((c) => <span key={c.k}>{c.r}</span>)}</div>
          {(dados?.itens ?? []).map((it, i) => (
            <button key={`${it.namespace ?? ""}/${it.nome}/${i}`} onClick={() => setSel(it)} style={grade}
              className={`grid w-full gap-2 border-t border-line px-3.5 py-2.5 text-left text-[12.5px] text-muted ${sel && sel.nome === it.nome && sel.namespace === it.namespace ? "bg-accent-soft" : "hover:bg-raised"}`}>
              {cols.map((c, ci) => {
                const v = c.fmt ? c.fmt(it[c.k], it) : String(it[c.k] ?? "—");
                return <span key={c.k} className={`truncate ${ci === 0 ? "font-semibold text-ink" : ""} ${c.cls ? tom(it[c.k]) : ""} ${c.k === "reinicios" && Number(it[c.k]) > 3 ? "text-danger" : ""}`} title={v}>{v}</span>;
              })}
            </button>
          ))}
          {dados && dados.itens.length === 0 && <div className="p-4"><Empty>{ponte.estado === "conectada" ? "Nada encontrado com esses filtros." : "Sem dados ao vivo (Ponte não conectada)."}</Empty></div>}
          {dados && <p className="px-3.5 py-3 font-mono text-[11px] text-faint">{ponte.estado === "conectada" ? "Atualiza ao vivo" : "Sem dados ao vivo"} · mostrando {dados.itens.length} de {dados.filtrados}{dados.filtrados !== dados.total ? ` (filtro; ${dados.total} no total)` : ""}</p>}
        </div>
      </div>
      {sel && <Detalhe clusterId={clusterId} tipo={tipo} item={sel} tick={tick} onFechar={() => setSel(null)} />}
    </div>
  );
}

type Aba = "resumo" | "yaml" | "eventos" | "logs";

function Detalhe({ clusterId, tipo, item, tick, onFechar }: { clusterId: number; tipo: string; item: Item; tick: number; onFechar: () => void }) {
  const [aba, setAba] = useState<Aba>(tipo === "pods" ? "logs" : "resumo");
  const [obj, setObj] = useState<Obj | null>(null);
  const [erro, setErro] = useState("");
  const [eventos, setEventos] = useState<Item[]>([]);
  const nome = String(item.nome);
  const ns = item.namespace ? String(item.namespace) : "";
  const query = (extra = "") => `tipo=${tipo}&nome=${encodeURIComponent(nome)}${ns ? `&namespace=${encodeURIComponent(ns)}` : ""}${extra}`;

  useEffect(() => {
    setObj(null); setErro("");
    if (tipo === "events") return;
    api<Obj>(`devops/clusters/${clusterId}/detalhe?${query()}`).then(setObj).catch((e) => setErro((e as Error).message));
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [clusterId, tipo, nome, ns]);
  useEffect(() => {
    if (aba === "eventos") api<Item[]>(`devops/clusters/${clusterId}/eventos-de?${query()}`).then(setEventos).catch(() => setEventos([]));
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [aba, clusterId, tipo, nome, ns, tick]);
  const abas: [Aba, string][] = [["resumo", "Resumo"], ["yaml", "YAML"], ["eventos", "Eventos"], ...(tipo === "pods" ? [["logs", "Logs"] as [Aba, string]] : [])];
  const estado = String(item.estado ?? "");
  return (
    <aside className="thin-scroll w-[380px] shrink-0 overflow-y-auto border-l border-line bg-raised p-3.5">
      <div className="flex items-start justify-between">
        <span className="font-mono text-[11px] text-accent">{ROTULO[tipo]}{ns ? ` · ${ns}` : ""}</span>
        <button onClick={onFechar} aria-label="Fechar detalhe" className="text-lg leading-none text-muted hover:text-ink">×</button>
      </div>
      <div className="my-2 break-all font-semibold">{nome}</div>
      {(estado || item.alerta) && <span className={`font-mono text-[11px] ${tom(estado)}`}>{[estado, item.alerta].filter(Boolean).join(" · ")}</span>}
      <div className="my-2.5 flex gap-3.5 border-b border-line text-[12.5px] text-muted">
        {abas.map(([id, r]) => <button key={id} onClick={() => setAba(id)} className={`pb-1.5 ${aba === id ? "border-b-2 border-accent text-accent" : ""}`}>{r}</button>)}
      </div>
      {erro && <Notice msg={{ kind: "err", text: erro }} />}
      {aba === "resumo" && <Resumo tipo={tipo} item={item} obj={obj} />}
      {aba === "yaml" && (
        tipo === "events" ? <p className="text-sm text-faint">Eventos não têm YAML nesta fase.</p>
          : obj ? <pre className="thin-scroll max-h-[60vh] overflow-auto whitespace-pre rounded-lg border border-line bg-ground p-2.5 font-mono text-[11px] leading-5" aria-label="YAML (somente leitura)">{toYaml(obj)}</pre>
            : !erro && <p className="text-sm text-muted">Carregando…</p>
      )}
      {aba === "eventos" && (eventos.length === 0 ? <p className="text-sm text-faint">Sem eventos para este recurso.</p> : (
        <ul className="divide-y divide-line text-xs">
          {eventos.map((e, i) => <li key={i} className="py-1.5"><span className={`mr-2 font-mono ${tom(e.tipo)}`}>{String(e.tipo)}</span><b>{String(e.motivo)}</b><span className="ml-2 text-faint">{idade(e.ultima)}</span><div className="break-words text-muted">{String(e.mensagem)}</div></li>)}
        </ul>
      ))}
      {aba === "logs" && tipo === "pods" && <Logs key={`${ns}/${nome}`} clusterId={clusterId} ns={ns} nome={nome} containers={String(item.containers ?? "").split(",").filter(Boolean)} />}
    </aside>
  );
}

function Kv({ r, v }: { r: string; v: unknown }) {
  return <div className="flex justify-between gap-3 border-t border-line py-1.5 text-[12.5px] text-muted"><span>{r}</span><b className="break-all text-right font-mono text-xs font-medium text-ink">{v == null || v === "" ? "—" : String(v)}</b></div>;
}

function Resumo({ tipo, item, obj }: { tipo: string; item: Item; obj: Obj | null }) {
  if (tipo === "events") return <div><Kv r="Tipo" v={item.tipo} /><Kv r="Motivo" v={item.motivo} /><Kv r="Objeto" v={item.objeto} /><Kv r="Vezes" v={item.vezes} /><Kv r="Mensagem" v={item.mensagem} /></div>;
  if (!obj) return <p className="text-sm text-muted">Carregando…</p>;
  if (tipo === "pods") {
    const c = g(obj, "spec.containers.0");
    return <div><Kv r="Nó" v={g(obj, "spec.nodeName")} /><Kv r="IP" v={g(obj, "status.podIP")} /><Kv r="Imagem" v={curto(c?.image, 48)} /><Kv r="Memória (limite)" v={g(c, "resources.limits.memory")} /><Kv r="CPU (limite)" v={g(c, "resources.limits.cpu")} /><Kv r="Pronto" v={item.pronto} /><Kv r="Reinícios" v={item.reinicios} /><Kv r="Criado" v={fmt(String(item.criado))} /></div>;
  }
  if (tipo === "deployments") {
    return <div><Kv r="Réplicas prontas" v={item.pronto} /><Kv r="Atualizadas" v={item.atualizados} /><Kv r="Disponíveis" v={item.disponiveis} /><Kv r="Estratégia" v={g(obj, "spec.strategy.type")} /><Kv r="Imagem" v={curto(g(obj, "spec.template.spec.containers.0.image"), 48)} /><Kv r="Criado" v={fmt(String(item.criado))} /></div>;
  }
  if (tipo === "nodes") {
    return <div><Kv r="Estado" v={item.estado} /><Kv r="Papéis" v={item.papeis} /><Kv r="Versão" v={item.versao} /><Kv r="Sistema" v={g(obj, "status.nodeInfo.osImage")} /><Kv r="Kernel" v={g(obj, "status.nodeInfo.kernelVersion")} /><Kv r="Runtime" v={g(obj, "status.nodeInfo.containerRuntimeVersion")} /><Kv r="CPU alocável" v={g(obj, "status.allocatable.cpu")} /><Kv r="Memória alocável" v={g(obj, "status.allocatable.memory")} /></div>;
  }
  return <div><Kv r="Estado" v={item.estado} /><Kv r="Criado" v={fmt(String(item.criado))} /></div>;
}

function Logs({ clusterId, ns, nome, containers }: { clusterId: number; ns: string; nome: string; containers: string[] }) {
  const [linhas, setLinhas] = useState(200);
  const [container, setContainer] = useState("");
  const [anterior, setAnterior] = useState(false);
  const [vivo, setVivo] = useState(false);
  const [texto, setTexto] = useState("");
  const [erro, setErro] = useState("");
  const ler = useCallback(() => {
    api<{ texto: string }>(`devops/clusters/${clusterId}/logs?namespace=${encodeURIComponent(ns)}&nome=${encodeURIComponent(nome)}&linhas=${linhas}${container ? `&container=${encodeURIComponent(container)}` : ""}${anterior ? "&anterior=true" : ""}`)
      .then((r) => { setTexto(r.texto); setErro(""); }).catch((e) => { setTexto(""); setErro((e as Error).message); });
  }, [clusterId, ns, nome, linhas, container, anterior]);
  useEffect(() => { setTexto(""); ler(); }, [ler]);
  useRepetir(ler, 3000, vivo);
  return (
    <div>
      <div className="mb-2 flex items-center gap-3 text-xs text-muted">
        {containers.length > 1 && (
          <select aria-label="Container" value={container} onChange={(e) => setContainer(e.target.value)} className={`${inputCls} !w-44 !py-1`}>
            <option value="">container: padrão</option>{containers.map((c) => <option key={c}>{c}</option>)}
          </select>
        )}
        <select aria-label="Linhas" value={linhas} onChange={(e) => setLinhas(Number(e.target.value))} className={`${inputCls} !w-28 !py-1`}>
          {[100, 200, 500, 1000].map((n) => <option key={n} value={n}>{n} linhas</option>)}
        </select>
        <label className="flex items-center gap-1"><input type="checkbox" checked={anterior} onChange={(e) => { setAnterior(e.target.checked); if (e.target.checked) setVivo(false); }} /> Execução anterior</label>
        <label className="flex items-center gap-1"><input type="checkbox" checked={vivo} disabled={anterior} onChange={(e) => setVivo(e.target.checked)} /> Acompanhar (3 s)</label>
        <Button size="sm" variant="ghost" onClick={ler}>Atualizar</Button>
      </div>
      <Notice msg={erro ? { kind: "err", text: erro } : null} />
      <div className="rounded-lg border border-line bg-ground p-2.5">
        <div className="mb-1.5 font-mono text-[11px] text-faint">logs{container ? ` de ${container}` : ""}{anterior ? " (execução anterior)" : ""} · últimas {linhas} linhas · máscara de segredos ligada</div>
        <pre className="thin-scroll max-h-[55vh] overflow-auto whitespace-pre-wrap break-words font-mono text-[11px] leading-[1.6] text-muted">{texto || (erro ? "" : "Sem linhas.")}</pre>
      </div>
    </div>
  );
}
