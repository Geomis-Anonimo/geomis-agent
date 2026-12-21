"use client";

import { useEffect, useState } from "react";
import { api } from "@/lib/api";
import { Button, Modal, Notice, Toggle, inputCls } from "@/components/ui";

/**
 * Peças do módulo DevOps, fase 2 (REGRAS.md 24): revelar o valor de UMA chave com senha (some em 30 s), variáveis de ambiente,
 * ligações com clique entre recursos e o formulário da janela de conexão. Nada de HTML cru: tudo é texto do React.
 * O valor revelado vive só no estado desta tela: não vai para localStorage, URL, log nem para o chat.
 */

type Obj = Record<string, any>;
export const SEGUNDOS_VISIVEL = 30;
const OCULTO = "••••••••••••";

export type Alvo = { tipo: string; namespace: string; nome: string };
export type Grupo = { rotulo: string; itens: Alvo[] };
export const ROTULO_TIPO: Record<string, string> = {
  nodes: "Nó", pods: "Pod", deployments: "Deployment", events: "Evento", namespaces: "Namespace", statefulsets: "StatefulSet", daemonsets: "DaemonSet",
  jobs: "Job", cronjobs: "CronJob", configmaps: "ConfigMap", secrets: "Secret", services: "Service", ingresses: "Ingress", pvcs: "PVC", pvs: "PV", storageclasses: "StorageClass",
};

type Valor = { valor: string | null; binario: boolean; bytes: number };

/** Pede a senha e confirma o que será mostrado: cluster, namespace, Secret e chave. A senha só vai no corpo desta chamada. */
function ConfirmarSenha({ linhas, onConfirmar, onCancelar }: { linhas: [string, string][]; onConfirmar: (senha: string) => Promise<void>; onCancelar: () => void }) {
  const [senha, setSenha] = useState("");
  const [erro, setErro] = useState("");
  const [busy, setBusy] = useState(false);
  async function enviar() {
    setBusy(true); setErro("");
    try { await onConfirmar(senha); setSenha(""); } catch (e) { setSenha(""); setErro((e as Error).message); } finally { setBusy(false); }
  }
  return (
    <Modal title="Mostrar o valor desta chave?" onClose={onCancelar}>
      <div className="font-mono text-[11px] text-warn">● AÇÃO SENSÍVEL</div>
      <p className="mt-2 text-sm text-muted">Confirme sua identidade. O valor aparece só nesta tela por {SEGUNDOS_VISIVEL} segundos.</p>
      <div className="my-4 rounded-lg border border-line bg-panel">
        {linhas.map(([r, v], i) => (
          <div key={r} className={`flex justify-between gap-3 px-3 py-2 text-[12.5px] text-muted ${i ? "border-t border-line" : ""}`}><span>{r}</span><b className="break-all text-right font-mono text-xs font-medium text-ink">{v}</b></div>
        ))}
      </div>
      <label className="block text-xs font-semibold text-muted">Sua senha do Geomis
        <input type="password" autoComplete="new-password" autoFocus value={senha} onChange={(e) => setSenha(e.target.value)} maxLength={72}
          onKeyDown={(e) => { if (e.key === "Enter" && senha && !busy) void enviar(); }} className={`${inputCls} mt-1`} />
      </label>
      <div className="mt-3 rounded-lg bg-[color-mix(in_srgb,var(--color-warn)_15%,transparent)] px-3 py-2 text-xs leading-5 text-warn">
        Fica registrado quem pediu, quando e qual chave. O valor nunca é gravado nem enviado ao chat.
      </div>
      <div className="mt-3"><Notice msg={erro ? { kind: "err", text: erro } : null} /></div>
      <div className="mt-4 flex justify-end gap-2">
        <Button variant="outline" onClick={onCancelar} disabled={busy}>Cancelar</Button>
        <Button onClick={() => void enviar()} disabled={busy || !senha}>Confirmar e mostrar</Button>
      </div>
    </Modal>
  );
}

/**
 * Uma chave (ou variável) com valor mascarado e botão "Mostrar" (por chave, nunca o Secret inteiro). Depois da senha o valor
 * aparece, some sozinho em 30 s (volta a ••••) e tem "Copiar". Também some se a aba for escondida ou a tela fechada.
 */
export function ChaveRevelavel({ nome, rotuloExtra, linhas, podeRevelar, pedir, mascarado }: {
  nome: string; rotuloExtra?: string; linhas: [string, string][]; podeRevelar: boolean; pedir: (senha: string) => Promise<Valor>; mascarado?: string;
}) {
  const [valor, setValor] = useState<Valor | null>(null);
  const [resta, setResta] = useState(0);
  const [pedindo, setPedindo] = useState(false);
  const [copiado, setCopiado] = useState(false);
  const ativo = valor !== null;

  useEffect(() => {
    if (!ativo) return;
    const t = window.setInterval(() => setResta((r) => r - 1), 1000);
    const esconder = () => { if (document.hidden) setValor(null); };
    document.addEventListener("visibilitychange", esconder);
    return () => { window.clearInterval(t); document.removeEventListener("visibilitychange", esconder); };
  }, [ativo]);
  useEffect(() => { if (ativo && resta <= 0) setValor(null); }, [ativo, resta]);
  useEffect(() => () => setValor(null), []);

  async function confirmar(senha: string) {
    const r = await pedir(senha);
    setValor(r); setResta(SEGUNDOS_VISIVEL); setPedindo(false);
  }
  async function copiar() {
    if (!valor?.valor) return;
    try { await navigator.clipboard.writeText(valor.valor); setCopiado(true); window.setTimeout(() => setCopiado(false), 1500); } catch { /* sem permissão: o usuário copia à mão */ }
  }
  return (
    <div className={`border-t border-line py-2.5 ${ativo ? "bg-[color-mix(in_srgb,var(--color-warn)_6%,transparent)]" : ""}`}>
      <div className="flex items-center justify-between gap-2 font-mono text-[12.5px] font-semibold">
        <span className="min-w-0 break-all">{nome}</span>
        {ativo ? <span className="shrink-0 text-[11px] font-medium text-warn">some em {Math.max(resta, 0)} s</span> : rotuloExtra && <span className="shrink-0 text-[11px] font-medium text-faint">{rotuloExtra}</span>}
      </div>
      <div className={`mt-1.5 flex min-h-8 items-center gap-2 rounded-lg border bg-ground px-2.5 py-1 font-mono text-xs ${ativo ? "border-warn text-warn" : "border-line text-muted"}`}>
        <span className="min-w-0 flex-1 whitespace-pre-wrap break-all" aria-label={ativo ? "Valor revelado" : "Valor oculto"}>
          {ativo ? (valor.binario ? `(valor binário ou grande, ${valor.bytes} B: não é mostrado)` : valor.valor) : (mascarado ?? OCULTO)}
        </span>
        {ativo
          ? <button className="shrink-0 text-[11px] font-semibold text-muted hover:text-accent" onClick={copiar} disabled={!valor.valor}>{copiado ? "Copiado" : "Copiar"}</button>
          : podeRevelar
            ? <button className="shrink-0 text-[11px] font-semibold text-accent hover:underline" onClick={() => setPedindo(true)}>Mostrar</button>
            : <span className="shrink-0 text-[11px] text-faint" title="Revelar valores está desligado neste cluster">desligado</span>}
      </div>
      {pedindo && <ConfirmarSenha linhas={linhas} onConfirmar={confirmar} onCancelar={() => setPedindo(false)} />}
    </div>
  );
}

const reveladoDe = (r: Valor): Valor => ({ valor: r.valor ?? null, binario: r.binario, bytes: r.bytes });

/** Chaves de um Secret: nome e tamanho em bytes; o valor só aparece depois de "Mostrar" + senha, uma chave por vez. */
export function ChavesDoSecret({ clusterId, clusterNome, namespace, nome, obj, podeRevelar }: {
  clusterId: number; clusterNome: string; namespace: string; nome: string; obj: Obj | null; podeRevelar: boolean;
}) {
  if (!obj) return <p className="text-sm text-muted">Carregando…</p>;
  const chaves = Object.entries({ ...(obj.data ?? {}), ...(obj.stringData ?? {}) } as Record<string, string>);
  return (
    <div>
      {chaves.length === 0 && <p className="text-sm text-faint">Este Secret não tem chaves.</p>}
      {chaves.map(([chave, v]) => {
        const bytes = /\((\d+) B\)/.exec(String(v))?.[1];
        return (
          <ChaveRevelavel key={chave} nome={chave} rotuloExtra={bytes ? `${bytes} B` : undefined} podeRevelar={podeRevelar}
            linhas={[["Cluster", clusterNome], ["Namespace", namespace], ["Secret", nome], ["Chave", chave]]}
            pedir={(senha) => api<Valor>(`devops/clusters/${clusterId}/secrets/revelar`, { method: "POST", body: JSON.stringify({ namespace, nome, chave, senha }) }).then(reveladoDe)} />
        );
      })}
      <div className="mt-3 rounded-lg bg-[color-mix(in_srgb,var(--color-warn)_15%,transparent)] px-3 py-2 text-xs leading-5 text-warn">
        Valor revelado só nesta tela: não é gravado, não vai para o chat nem para o histórico. A revelação é auditada (quem, quando, chave).
        {!podeRevelar && " Revelar valores está desligado neste cluster (cadastro do cluster › Permitir revelar valores de Secrets)."}
      </div>
    </div>
  );
}

function ValorDeConfigMap({ clusterId, namespace, nome, chave }: { clusterId: number; namespace: string; nome: string; chave: string }) {
  const [txt, setTxt] = useState<string>("…");
  useEffect(() => {
    api<Obj>(`devops/clusters/${clusterId}/detalhe?tipo=configmaps&nome=${encodeURIComponent(nome)}&namespace=${encodeURIComponent(namespace)}`)
      .then((o) => { const v = o?.data?.[chave]; setTxt(typeof v === "string" ? v : "(chave não encontrada)"); })
      .catch(() => setTxt("(não foi possível ler o ConfigMap)"));
  }, [clusterId, namespace, nome, chave]);
  return <span className="whitespace-pre-wrap break-all">{txt}</span>;
}

/** Variáveis de ambiente de um pod ou Deployment: valor direto, ConfigMap (mostra o valor), Secret ("vem do Secret X, chave Y") ou mascarada. */
export function VariaveisDeAmbiente({ clusterId, clusterNome, tipo, namespace, nome, obj, podeRevelar, ir }: {
  clusterId: number; clusterNome: string; tipo: "pods" | "deployments"; namespace: string; nome: string; obj: Obj; podeRevelar: boolean; ir: (a: Alvo) => void;
}) {
  const spec: Obj | undefined = tipo === "pods" ? obj.spec : obj.spec?.template?.spec;
  const conts: Obj[] = [...(spec?.initContainers ?? []), ...(spec?.containers ?? [])];
  const com = conts.filter((c) => (c.env ?? []).length > 0 || (c.envFrom ?? []).length > 0);
  if (com.length === 0) return null;
  return (
    <div className="mt-3">
      <h4 className="mb-1 text-[11px] font-semibold uppercase tracking-wider text-faint">Variáveis de ambiente</h4>
      {com.map((c) => (
        <div key={String(c.name)} className="mb-2">
          {com.length > 1 && <div className="font-mono text-[11px] text-accent">container {String(c.name)}</div>}
          {((c.envFrom ?? []) as Obj[]).map((e, i) => {
            const sec = e.secretRef?.name as string | undefined; const cm = e.configMapRef?.name as string | undefined;
            return <div key={`f${i}`} className="border-t border-line py-1.5 text-xs text-muted">envFrom {sec ? <>Secret <button className="font-mono text-accent hover:underline" onClick={() => ir({ tipo: "secrets", namespace, nome: sec })}>{sec}</button></> : null}{cm ? <>ConfigMap <button className="font-mono text-accent hover:underline" onClick={() => ir({ tipo: "configmaps", namespace, nome: cm })}>{cm}</button></> : null}</div>;
          })}
          {((c.env ?? []) as Obj[]).map((e) => {
            const nomeEnv = String(e.name);
            const sk = e.valueFrom?.secretKeyRef; const ck = e.valueFrom?.configMapKeyRef;
            if (sk) {
              const sn = String(sk.name), chave = String(sk.key);
              return (
                <div key={nomeEnv}>
                  <ChaveRevelavel nome={nomeEnv} rotuloExtra={`vem do Secret ${sn}, chave ${chave}`} podeRevelar={podeRevelar}
                    linhas={[["Cluster", clusterNome], ["Namespace", namespace], ["Secret", sn], ["Chave", chave]]}
                    pedir={(senha) => api<Valor>(`devops/clusters/${clusterId}/secrets/revelar`, { method: "POST", body: JSON.stringify({ namespace, nome: sn, chave, senha }) }).then(reveladoDe)} />
                  <button className="mb-1 text-[11px] text-accent hover:underline" onClick={() => ir({ tipo: "secrets", namespace, nome: sn })}>abrir o Secret {sn} →</button>
                </div>
              );
            }
            if (ck) {
              const cn = String(ck.name), chave = String(ck.key);
              return (
                <div key={nomeEnv} className="border-t border-line py-2.5">
                  <div className="flex justify-between gap-2 font-mono text-[12.5px] font-semibold"><span className="break-all">{nomeEnv}</span><span className="text-[11px] font-medium text-faint">ConfigMap {cn}, chave {chave}</span></div>
                  <div className="mt-1.5 rounded-lg border border-line bg-ground px-2.5 py-1.5 font-mono text-xs text-muted"><ValorDeConfigMap clusterId={clusterId} namespace={namespace} nome={cn} chave={chave} /></div>
                  <button className="mt-1 text-[11px] text-accent hover:underline" onClick={() => ir({ tipo: "configmaps", namespace, nome: cn })}>abrir o ConfigMap {cn} →</button>
                </div>
              );
            }
            if (e.valueFrom) return <div key={nomeEnv} className="flex justify-between gap-2 border-t border-line py-1.5 font-mono text-xs"><b>{nomeEnv}</b><span className="text-faint">vem de {Object.keys(e.valueFrom)[0]}</span></div>;
            if (e.value === "***") {
              return <ChaveRevelavel key={nomeEnv} nome={nomeEnv} rotuloExtra="mascarada" mascarado="***" podeRevelar={podeRevelar}
                linhas={[["Cluster", clusterNome], ["Namespace", namespace], [tipo === "pods" ? "Pod" : "Deployment", nome], ["Container", String(c.name)], ["Variável", nomeEnv]]}
                pedir={(senha) => api<Valor>(`devops/clusters/${clusterId}/envs/revelar`, { method: "POST", body: JSON.stringify({ tipo, namespace, nome, container: String(c.name), env: nomeEnv, senha }) }).then(reveladoDe)} />;
            }
            return <div key={nomeEnv} className="flex justify-between gap-3 border-t border-line py-1.5 font-mono text-xs"><b className="break-all">{nomeEnv}</b><span className="break-all text-right text-muted">{String(e.value ?? "")}</span></div>;
          })}
        </div>
      ))}
    </div>
  );
}

/** Ligações com clique: Service → pods, Ingress → Services, PVC → pods, pod → dono e PVCs, Secret/ConfigMap → "Usado por". */
export function Ligacoes({ clusterId, tipo, namespace, nome, tick, ir, so }: { clusterId: number; tipo: string; namespace: string; nome: string; tick: number; ir: (a: Alvo) => void; so?: "usado" }) {
  const [grupos, setGrupos] = useState<Grupo[] | null>(null);
  useEffect(() => {
    api<Grupo[]>(`devops/clusters/${clusterId}/ligacoes?tipo=${tipo}&nome=${encodeURIComponent(nome)}${namespace ? `&namespace=${encodeURIComponent(namespace)}` : ""}`).then(setGrupos).catch(() => setGrupos([]));
  }, [clusterId, tipo, namespace, nome, tick]);
  if (!grupos) return <p className="text-sm text-muted">Carregando…</p>;
  if (grupos.length === 0) return so ? <p className="text-sm text-faint">Nenhum pod, Deployment ou StatefulSet encontrado que use este recurso (considerando só os tipos liberados neste cluster).</p> : null;
  return (
    <div className="mt-3">
      {grupos.map((g) => (
        <div key={g.rotulo} className="mb-2">
          <h4 className="mb-1 text-[11px] font-semibold uppercase tracking-wider text-faint">{g.rotulo}</h4>
          <ul className="space-y-0.5">
            {g.itens.map((a) => (
              <li key={`${a.tipo}/${a.namespace}/${a.nome}`}>
                <button className="max-w-full truncate rounded px-1 py-0.5 text-left font-mono text-xs text-accent hover:bg-accent-soft" onClick={() => ir(a)} title={`Abrir ${ROTULO_TIPO[a.tipo] ?? a.tipo} ${a.nome}`}>
                  <span className="mr-1.5 text-faint">{ROTULO_TIPO[a.tipo] ?? a.tipo}</span>{a.nome}
                </button>
              </li>
            ))}
            {g.itens.length === 0 && <li className="text-xs text-faint">nenhum encontrado</li>}
          </ul>
        </div>
      ))}
    </div>
  );
}

// ---------------------------------------------------------------- janela de conexão (cadastro)

export type JanelaCfg = { ativa: boolean; dias: number[]; inicio: string; fim: string; fuso: string; aberta?: boolean };
export const JANELA_PADRAO: JanelaCfg = { ativa: false, dias: [1, 2, 3, 4, 5, 6, 7], inicio: "06:00", fim: "22:00", fuso: "America/Sao_Paulo" };
const DIAS = [[1, "Seg"], [2, "Ter"], [3, "Qua"], [4, "Qui"], [5, "Sex"], [6, "Sáb"], [7, "Dom"]] as const;
const min = (h: string) => Number(h.slice(0, 2)) * 60 + Number(h.slice(3, 5));
const FUSOS = ["America/Sao_Paulo", "America/Manaus", "America/Fortaleza", "America/Cuiaba", "UTC", "Europe/Lisbon"];

/** Barra de 24 h com o trecho ligado. */
function BarraJanela({ inicio, fim }: { inicio: string; fim: string }) {
  if (!/^\d{2}:\d{2}$/.test(inicio) || !/^\d{2}:\d{2}$/.test(fim) || inicio === fim) return null;
  const i = min(inicio) / 14.4, f = min(fim) / 14.4;
  const trechos = i < f ? [[i, f]] : [[0, f], [i, 100]];
  return (
    <div>
      <div className="relative mt-2 h-6 rounded-lg bg-line" role="img" aria-label={`Ligada das ${inicio} às ${fim}`}>
        {trechos.map(([a, b]) => <i key={a} className="absolute bottom-0 top-0 rounded-lg bg-accent" style={{ left: `${a}%`, width: `${b - a}%` }} />)}
      </div>
      <div className="mt-1 flex justify-between font-mono text-[10px] text-faint"><span>00h</span><span>06h</span><span>12h</span><span>18h</span><span>24h</span></div>
    </div>
  );
}

export function JanelaForm({ valor, onChange }: { valor: JanelaCfg; onChange: (j: JanelaCfg) => void }) {
  const set = (p: Partial<JanelaCfg>) => onChange({ ...valor, ...p });
  const fusos = FUSOS.includes(valor.fuso) ? FUSOS : [valor.fuso, ...FUSOS];
  return (
    <div>
      <label className="flex items-center justify-between gap-3 text-sm">
        <span>Limitar a Ponte a uma janela de horário
          <small className="block text-[11px] text-faint">Fora dela o Geomis recusa a Ponte e a Ponte se desconecta. Desligado = sempre ligado.</small></span>
        <Toggle checked={valor.ativa} onChange={(v) => set({ ativa: v })} label="Limitar a Ponte a uma janela de horário" />
      </label>
      {valor.ativa && (
        <div className="mt-3 space-y-3">
          <div>
            <span className="mb-1 block text-xs font-medium text-muted">Dias</span>
            <div className="flex flex-wrap gap-1.5">
              {DIAS.map(([n, r]) => {
                const on = valor.dias.includes(n);
                return <button key={n} type="button" aria-pressed={on} onClick={() => set({ dias: on ? valor.dias.filter((d) => d !== n) : [...valor.dias, n].sort() })}
                  className={`h-8 w-10 rounded-lg text-xs font-semibold ${on ? "bg-accent-soft text-accent" : "border border-line text-muted"}`}>{r}</button>;
              })}
            </div>
          </div>
          <div className="grid grid-cols-3 gap-2">
            <label className="block text-xs font-medium text-muted">Liga às<input type="time" className={`${inputCls} mt-1`} value={valor.inicio} onChange={(e) => set({ inicio: e.target.value })} /></label>
            <label className="block text-xs font-medium text-muted">Desliga às<input type="time" className={`${inputCls} mt-1`} value={valor.fim} onChange={(e) => set({ fim: e.target.value })} /></label>
            <label className="block text-xs font-medium text-muted">Fuso
              <select className={`${inputCls} mt-1`} value={valor.fuso} onChange={(e) => set({ fuso: e.target.value })}>{fusos.map((f) => <option key={f}>{f}</option>)}</select></label>
          </div>
          <BarraJanela inicio={valor.inicio} fim={valor.fim} />
          <div className="rounded-lg bg-[color-mix(in_srgb,var(--color-warn)_15%,transparent)] px-3 py-2 text-xs leading-5 text-warn">
            Sem leitura fora da janela: não chegam alertas. Sem exceção e sem &quot;ligar agora&quot;. Para mudar, altere a janela aqui (pede sua senha) e no
            .env da Ponte (<code>WINDOW_START</code>, <code>WINDOW_END</code> e <code>TZ</code>). Na dúvida entre as duas, vale a mais restritiva. Os dias da semana valem só aqui.
          </div>
        </div>
      )}
    </div>
  );
}

/** Texto curto do estado fora da janela (cards e cabeçalho). */
export function textoRetrato(r: { em: string; nosProntos: number; nosTotal: number; pods: number } | undefined, fmtHora: (iso: string) => string): string {
  return r ? `Último retrato: ${fmtHora(r.em)}, ${r.nosProntos}/${r.nosTotal} nós, ${r.pods} pods.` : "Ainda sem retrato deste cluster.";
}

