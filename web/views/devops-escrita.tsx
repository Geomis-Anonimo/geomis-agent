"use client";

import { useCallback, useEffect, useState } from "react";
import { api, fmt } from "@/lib/api";
import { Badge, Button, Card, Empty, Field, Modal, Notice, inputCls, useAction } from "@/components/ui";

/**
 * Módulo DevOps, fase 3 (REGRAS.md 24): escrita com proposta, comparador de diff e aprovação.
 * Nada é aplicado sem o diff mostrado e aprovado. Não há excluir nem YAML livre. Nada de HTML cru.
 */

export type EscritaCfg = { ligada: boolean; namespaces: string[]; acoes: string[]; maxReplicas: number; maxPorHora: number };
export const ESCRITA_PADRAO: EscritaCfg = { ligada: false, namespaces: [], acoes: ["reiniciar", "escalar", "rollback", "pausar", "deployment", "configmap"], maxReplicas: 10, maxPorHora: 20 };
export const ACOES_ESCRITA: { id: string; rotulo: string; dica?: string }[] = [
  { id: "reiniciar", rotulo: "Reiniciar rollout" },
  { id: "escalar", rotulo: "Escalar réplicas", dica: "Escalar para 0 pede confirmação reforçada." },
  { id: "rollback", rotulo: "Rollback" },
  { id: "pausar", rotulo: "Pausar e retomar rollout" },
  { id: "deployment", rotulo: "Editar Deployment", dica: "Imagem, env e resources." },
  { id: "configmap", rotulo: "Editar ConfigMap" },
  { id: "secret", rotulo: "Editar Secret", dica: "Só no painel, com senha. Valor nunca gravado." },
];

type Obj = Record<string, any>;
type ClusterEscrita = { id: number; nome: string; escrita: EscritaCfg };
type Linha = { t: "=" | "-" | "+" | "@"; x: string; n?: number; d?: number; extra?: string };
export type Proposta = {
  id: number; clusterId: number; cluster: string; ambiente: string; acao: string; tipo: string; namespace: string; nome: string; recurso: string; resumo: string;
  status: string; origem: string; pedidaPor: string; decididoPor: string | null; canal: string | null; criadaEm: string; expiraEm: string; decididaEm: string | null;
  segundos: number; hash: string; parar: boolean; rollout: string | null; rolloutDetalhe: string | null; detalhe: string | null; podeDesfazer: boolean; desfazId: number | null;
  linhas?: Linha[]; resourceVersion?: string; caminhos?: string[]; janelaAberta?: boolean; escritaLiberada?: boolean; quemUsa?: string[];
};

const STATUS: Record<string, { r: string; tom: "warn" | "ok" | "danger" | "neutral" | "accent" }> = {
  pendente: { r: "Aguardando aprovação", tom: "warn" }, aplicando: { r: "Aplicando…", tom: "accent" }, aplicada: { r: "Aplicada", tom: "ok" },
  recusada: { r: "Recusada", tom: "neutral" }, expirada: { r: "Expirada", tom: "neutral" }, conflito: { r: "Conflito", tom: "danger" }, falhou: { r: "Falhou", tom: "danger" },
};
const ROLLOUT: Record<string, string> = { acompanhando: "acompanhando o rollout…", concluido: "rollout concluído", falhou: "rollout falhou", nao_se_aplica: "aplicado (sem rollout)", sem_resposta: "sem notícia do rollout: confira o cluster" };

const propor = (clusterId: number, acao: string, namespace: string, nome: string, params: Obj) =>
  api<Proposta>(`devops/clusters/${clusterId}/propostas`, { method: "POST", body: JSON.stringify({ acao, namespace, nome, params }) });

// ================================================================== ações no detalhe do recurso

type Form = "imagem" | "escalar" | "rollback" | "env" | "resources" | "configmap" | "secret";

/** Botões de escrita no detalhe de um Deployment, ConfigMap ou Secret. Todos só criam uma proposta. */
export function AcoesDeEscrita({ cluster, tipo, namespace, nome, obj, onProposta }: {
  cluster: ClusterEscrita; tipo: string; namespace: string; nome: string; obj: Obj | null; onProposta: (id: number) => void;
}) {
  const [form, setForm] = useState<Form | null>(null);
  const { busy, msg, setMsg, run } = useAction();
  const e = cluster.escrita;
  if (!e.ligada || !["deployments", "configmaps", "secrets"].includes(tipo)) return null;
  if (!e.namespaces.includes(namespace)) return <p className="my-2 text-[11px] text-faint">Escrita não liberada no namespace {namespace}.</p>;
  const tem = (a: string) => e.acoes.includes(a);
  const enviar = (acao: string, params: Obj) => run(async () => {
    const p = await propor(cluster.id, acao, namespace, nome, params);
    setForm(null);
    onProposta(p.id);
  });
  const botao = (rotulo: string, grupo: string, onClick: () => void, principal = false) => (
    <Button size="sm" variant={principal ? "primary" : "outline"} disabled={busy || !obj || !tem(grupo)} title={tem(grupo) ? undefined : "Desligado no cadastro do cluster"} onClick={onClick}>{rotulo}</Button>
  );
  const pausado = obj?.spec?.paused === true;
  return (
    <div className="my-2.5">
      <div className="flex flex-wrap gap-1.5">
        {tipo === "deployments" && (
          <>
            {botao("Deploy nova imagem", "deployment", () => setForm("imagem"), true)}
            {botao("Reiniciar", "reiniciar", () => enviar("reiniciar", {}))}
            {botao("Escalar", "escalar", () => setForm("escalar"))}
            {botao(pausado ? "Retomar" : "Pausar", "pausar", () => enviar("pausar", { pausado: !pausado }))}
            {botao("Rollback", "rollback", () => setForm("rollback"))}
            {botao("Editar env", "deployment", () => setForm("env"))}
            {botao("Editar resources", "deployment", () => setForm("resources"))}
          </>
        )}
        {tipo === "configmaps" && botao("Editar ConfigMap", "configmap", () => setForm("configmap"))}
        {tipo === "secrets" && botao("Editar Secret", "secret", () => setForm("secret"))}
        <Button size="sm" variant="outline" disabled title="Excluir não existe no Geomis">Excluir (indisponível)</Button>
      </div>
      {!form && <div className="mt-2"><Notice msg={msg} onClose={() => setMsg(null)} /></div>}
      {form && obj && (
        <Modal title={`${nome} · ${namespace}`} onClose={() => { setForm(null); setMsg(null); }}>
          <Formulario form={form} obj={obj} maxReplicas={e.maxReplicas} busy={busy} onCancelar={() => { setForm(null); setMsg(null); }} onEnviar={enviar} />
          <div className="mt-3"><Notice msg={msg} /></div>
        </Modal>
      )}
    </div>
  );
}

function Rodape({ busy, pode, onCancelar, onOk }: { busy: boolean; pode: boolean; onCancelar: () => void; onOk: () => void }) {
  return (
    <>
      <p className="mt-3 rounded-lg bg-accent-soft px-3 py-2 text-xs text-accent">Nada é aplicado agora. “Ver alterações” cria uma proposta com o comparador de diff, para você aprovar.</p>
      <div className="mt-3 flex gap-2">
        <Button onClick={onOk} disabled={busy || !pode}>Ver alterações</Button>
        <Button variant="outline" onClick={onCancelar} disabled={busy}>Cancelar</Button>
      </div>
    </>
  );
}

function Formulario({ form, obj, maxReplicas, busy, onCancelar, onEnviar }: {
  form: Form; obj: Obj; maxReplicas: number; busy: boolean; onCancelar: () => void; onEnviar: (acao: string, params: Obj) => void;
}) {
  const containers: Obj[] = obj.spec?.template?.spec?.containers ?? [];
  const [container, setContainer] = useState<string>(containers[0]?.name ?? "");
  const c = containers.find((x) => x.name === container) ?? containers[0];
  const seletor = containers.length > 1 && (
    <Field label="Container" className="mb-3">
      <select className={inputCls} value={container} onChange={(e) => setContainer(e.target.value)}>{containers.map((x) => <option key={x.name}>{x.name}</option>)}</select>
    </Field>
  );
  const resto = { busy, onCancelar };
  if (form === "imagem") return <>{seletor}<FormImagem key={container} c={c} onEnviar={onEnviar} {...resto} /></>;
  if (form === "env") return <>{seletor}<FormEnv key={container} c={c} onEnviar={onEnviar} {...resto} /></>;
  if (form === "resources") return <>{seletor}<FormResources key={container} c={c} onEnviar={onEnviar} {...resto} /></>;
  if (form === "escalar") return <FormEscalar atual={obj.spec?.replicas ?? 1} max={maxReplicas} onEnviar={onEnviar} {...resto} />;
  if (form === "rollback") return <FormRollback atual={obj.metadata?.annotations?.["deployment.kubernetes.io/revision"]} onEnviar={onEnviar} {...resto} />;
  return <FormChaves secret={form === "secret"} dados={(obj.data ?? {}) as Record<string, string>} onEnviar={onEnviar} {...resto} />;
}

type FormBase = { busy: boolean; onCancelar: () => void; onEnviar: (acao: string, params: Obj) => void };

function FormImagem({ c, busy, onCancelar, onEnviar }: FormBase & { c: Obj }) {
  const [imagem, setImagem] = useState<string>(c?.image ?? "");
  return (
    <div>
      <div className="mb-3 text-xs text-muted">Imagem atual<div className="break-all font-mono text-ink">{c?.image}</div></div>
      <Field label="Nova imagem (tag ou digest)" hint={`Só muda a imagem do container ${c?.name}.`}>
        <input className={`${inputCls} font-mono`} value={imagem} onChange={(e) => setImagem(e.target.value)} />
      </Field>
      <Rodape busy={busy} pode={!!imagem.trim() && imagem.trim() !== c?.image} onCancelar={onCancelar} onOk={() => onEnviar("imagem", { container: c.name, imagem: imagem.trim() })} />
    </div>
  );
}

function FormEscalar({ atual, max, busy, onCancelar, onEnviar }: FormBase & { atual: number; max: number }) {
  const [n, setN] = useState(String(atual));
  const v = Number(n);
  const ok = n !== "" && Number.isInteger(v) && v >= 0 && v <= max && v !== atual;
  return (
    <div>
      <Field label={`Réplicas (atual: ${atual})`} hint={`Máximo deste cluster: ${max}.`}>
        <input className={inputCls} type="number" min={0} max={max} value={n} onChange={(e) => setN(e.target.value)} />
      </Field>
      {v > max && <p className="mt-2 text-xs text-danger">Acima do máximo: será recusado.</p>}
      {n === "0" && <p className="mt-2 rounded-lg bg-[color-mix(in_srgb,var(--color-danger)_12%,transparent)] px-3 py-2 text-xs font-semibold text-danger">Isso para o serviço.</p>}
      <Rodape busy={busy} pode={ok} onCancelar={onCancelar} onOk={() => onEnviar("escalar", { replicas: v })} />
    </div>
  );
}

function FormRollback({ atual, busy, onCancelar, onEnviar }: FormBase & { atual?: string }) {
  const [rev, setRev] = useState("");
  return (
    <div>
      <Field label="Revisão de destino" hint={`Revisão atual: ${atual ? `#${atual}` : "—"}. Vazio = a anterior. O diff mostra o que volta.`}>
        <input className={inputCls} type="number" min={1} value={rev} onChange={(e) => setRev(e.target.value)} placeholder="anterior" />
      </Field>
      <Rodape busy={busy} pode onCancelar={onCancelar} onOk={() => onEnviar("rollback", rev ? { revisao: Number(rev) } : {})} />
    </div>
  );
}

function FormEnv({ c, busy, onCancelar, onEnviar }: FormBase & { c: Obj }) {
  const env: Obj[] = c?.env ?? [];
  const [valores, setValores] = useState<Record<string, string>>({});
  const [remover, setRemover] = useState<string[]>([]);
  const [nome, setNome] = useState("");
  const [valor, setValor] = useState("");
  const mudancas: Obj[] = [
    ...Object.entries(valores).filter(([k, v]) => v !== "" && !remover.includes(k)).map(([k, v]) => ({ nome: k, valor: v })),
    ...remover.map((k) => ({ nome: k, valor: null })),
    ...(nome.trim() ? [{ nome: nome.trim(), valor }] : []),
  ];
  return (
    <div>
      <p className="mb-2 text-xs text-faint">Preencha só o que muda. Valores sensíveis aparecem mascarados e continuam mascarados no diff.</p>
      {env.map((v) => (
        <div key={v.name} className="border-t border-line py-2">
          <div className="flex items-center justify-between gap-2">
            <span className="break-all font-mono text-xs font-semibold">{v.name}</span>
            {!v.valueFrom && <label className="flex items-center gap-1 text-[11px] text-muted"><input type="checkbox" checked={remover.includes(v.name)} onChange={(e) => setRemover(e.target.checked ? [...remover, v.name] : remover.filter((x) => x !== v.name))} /> remover</label>}
          </div>
          {v.valueFrom
            ? <p className="text-[11px] text-faint">Vem de um Secret ou ConfigMap: edite a origem.</p>
            : <input aria-label={`Novo valor de ${v.name}`} className={`${inputCls} mt-1 !py-1 font-mono`} disabled={remover.includes(v.name)} placeholder={String(v.value ?? "")} value={valores[v.name] ?? ""} onChange={(e) => setValores({ ...valores, [v.name]: e.target.value })} />}
        </div>
      ))}
      <div className="grid grid-cols-2 gap-2 border-t border-line pt-2">
        <input aria-label="Nome da variável nova" className={`${inputCls} !py-1 font-mono`} placeholder="NOVA_VARIAVEL" value={nome} onChange={(e) => setNome(e.target.value)} />
        <input aria-label="Valor da variável nova" className={`${inputCls} !py-1 font-mono`} placeholder="valor" value={valor} onChange={(e) => setValor(e.target.value)} />
      </div>
      <Rodape busy={busy} pode={mudancas.length > 0} onCancelar={onCancelar} onOk={() => onEnviar("env", { container: c.name, mudancas })} />
    </div>
  );
}

const CAMPOS_RES = [["requests", "cpu"], ["requests", "memory"], ["limits", "cpu"], ["limits", "memory"]] as const;

function FormResources({ c, busy, onCancelar, onEnviar }: FormBase & { c: Obj }) {
  const atual = (b: string, k: string) => String(c?.resources?.[b]?.[k] ?? "");
  const [v, setV] = useState<Record<string, string>>(() => Object.fromEntries(CAMPOS_RES.map(([b, k]) => [`${b}.${k}`, atual(b, k)])));
  const mudou = CAMPOS_RES.filter(([b, k]) => v[`${b}.${k}`].trim() !== atual(b, k));
  const params: Obj = { container: c?.name };
  for (const [b, k] of mudou) (params[b] ??= {})[k] = v[`${b}.${k}`].trim();
  return (
    <div>
      <div className="grid grid-cols-2 gap-3">
        {CAMPOS_RES.map(([b, k]) => (
          <Field key={`${b}.${k}`} label={`${b}.${k}`}>
            <input className={`${inputCls} font-mono`} placeholder={k === "cpu" ? "250m" : "512Mi"} value={v[`${b}.${k}`]} onChange={(e) => setV({ ...v, [`${b}.${k}`]: e.target.value })} />
          </Field>
        ))}
      </div>
      <p className="mt-2 text-[11px] text-faint">Campo vazio remove o valor.</p>
      <Rodape busy={busy} pode={mudou.length > 0} onCancelar={onCancelar} onOk={() => onEnviar("resources", params)} />
    </div>
  );
}

/** ConfigMap e Secret: por chave, só chaves que já existem. O valor de Secret é digitado aqui e não é guardado. */
function FormChaves({ secret, dados, busy, onCancelar, onEnviar }: FormBase & { secret: boolean; dados: Record<string, string> }) {
  const [v, setV] = useState<Record<string, string>>({});
  const [varias, setVarias] = useState<Record<string, boolean>>({});
  const mudadas = Object.fromEntries(Object.entries(v).filter(([k, x]) => (secret ? x !== "" : x !== dados[k])));
  return (
    <div>
      <p className="mb-2 text-xs text-faint">
        {secret ? "Digite o valor novo só nas chaves que mudam. Ele não é gravado em lugar nenhum." : "Altere só as chaves que mudam. Onde o valor está mascarado (***), escreva o valor completo."} Alterar não reinicia os pods.
      </p>
      {Object.keys(dados).map((k) => (
        <div key={k} className="border-t border-line py-2">
          <div className="flex items-center justify-between gap-2">
            <span className="break-all font-mono text-xs font-semibold">{k}</span>
            {secret && <label className="flex items-center gap-1 text-[11px] text-muted"><input type="checkbox" checked={!!varias[k]} onChange={(e) => setVarias({ ...varias, [k]: e.target.checked })} /> várias linhas</label>}
          </div>
          {secret && !varias[k]
            ? <input aria-label={`Valor novo de ${k}`} type="password" autoComplete="new-password" className={`${inputCls} mt-1`} placeholder={dados[k]} value={v[k] ?? ""} onChange={(e) => setV({ ...v, [k]: e.target.value })} />
            : <textarea aria-label={`Valor novo de ${k}`} autoComplete="off" spellCheck={false} rows={secret ? 4 : 3} className={`${inputCls} mt-1 font-mono !text-xs`} placeholder={secret ? dados[k] : undefined} value={secret ? v[k] ?? "" : v[k] ?? dados[k]} onChange={(e) => setV({ ...v, [k]: e.target.value })} />}
        </div>
      ))}
      <Rodape busy={busy} pode={Object.keys(mudadas).length > 0} onCancelar={onCancelar} onOk={() => onEnviar(secret ? "secret" : "configmap", { chaves: mudadas })} />
    </div>
  );
}

// ================================================================== comparador de diff

const COR: Record<string, string> = {
  "-": "bg-[color-mix(in_srgb,var(--color-danger)_14%,transparent)] text-danger",
  "+": "bg-[color-mix(in_srgb,var(--color-ok)_14%,transparent)] text-ok",
  "=": "text-muted",
  "@": "bg-raised text-faint",
};

/** Emparelha os blocos de "-" e "+" para a visão lado a lado. */
function ladoALado(linhas: Linha[]): [Linha | null, Linha | null][] {
  const out: [Linha | null, Linha | null][] = [];
  let menos: Linha[] = [], mais: Linha[] = [];
  const soltar = () => {
    for (let i = 0; i < Math.max(menos.length, mais.length); i++) out.push([menos[i] ?? null, mais[i] ?? null]);
    menos = []; mais = [];
  };
  for (const l of linhas) {
    if (l.t === "-") menos.push(l);
    else if (l.t === "+") mais.push(l);
    else { soltar(); out.push([l, l]); }
  }
  soltar();
  return out;
}

function Diff({ linhas, lado }: { linhas: Linha[]; lado: boolean }) {
  if (lado) {
    return (
      <div className="thin-scroll overflow-auto rounded-lg border border-line bg-ground font-mono text-xs leading-[1.75]">
        {ladoALado(linhas).map(([a, b], i) => a?.t === "@" ? <div key={i} className={`px-2.5 ${COR["@"]}`}>@@ {a.x} @@</div> : (
          <div key={i} className="grid grid-cols-2">
            {[[a, a?.n] as const, [b, b?.d] as const].map(([l, num], k) => (
              <div key={k} className={`flex min-w-0 gap-2 px-2 ${k ? "border-l border-line" : ""} ${l ? COR[l.t] : "bg-raised"}`}>
                <span className="w-8 shrink-0 text-faint">{num}</span>
                <span className="min-w-0 flex-1 whitespace-pre-wrap break-all">{l?.x}</span>
                {l?.extra && <span className="shrink-0 text-faint">{l.extra}</span>}
              </div>
            ))}
          </div>
        ))}
      </div>
    );
  }
  return (
    <div className="thin-scroll overflow-auto rounded-lg border border-line bg-ground font-mono text-xs leading-[1.75]">
      {linhas.map((l, i) => l.t === "@" ? <div key={i} className={`px-2.5 ${COR["@"]}`}>@@ {l.x} @@</div> : (
        <div key={i} className={`grid grid-cols-[2.5rem_2.5rem_1rem_1fr_auto] px-2.5 ${COR[l.t]}`}>
          <span className="text-faint">{l.n}</span><span className="text-faint">{l.d}</span><span>{l.t === "=" ? "" : l.t}</span>
          <span className="whitespace-pre-wrap break-all">{l.x}</span><span className="pl-2 text-faint">{l.extra}</span>
        </div>
      ))}
    </div>
  );
}

// ================================================================== tela da proposta

const relogio = (s: number) => `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`;

export function PropostaTela({ id, onVoltar, onProposta }: { id: number; onVoltar: () => void; onProposta: (id: number) => void }) {
  const [p, setP] = useState<Proposta | null>(null);
  const [resta, setResta] = useState(0);
  const [lado, setLado] = useState(false);
  const [senha, setSenha] = useState("");
  const [confirmo, setConfirmo] = useState(false);
  const { busy, msg, setMsg, run } = useAction();
  const receber = useCallback((r: Proposta) => { setP(r); setResta(r.segundos); }, []);
  const ler = useCallback(() => api<Proposta>(`devops/propostas/${id}`).then(receber).catch((e) => setMsg({ kind: "err", text: (e as Error).message })), [id, receber, setMsg]);
  useEffect(() => { setP(null); setSenha(""); setConfirmo(false); setMsg(null); ler(); }, [ler, setMsg]);
  const vivo = !!p && (p.status === "pendente" || p.status === "aplicando" || p.rollout === "acompanhando");
  useEffect(() => {
    if (!vivo) return;
    const a = window.setInterval(() => { if (!document.hidden) ler(); }, 3000);
    const b = window.setInterval(() => setResta((s) => Math.max(0, s - 1)), 1000);
    return () => { window.clearInterval(a); window.clearInterval(b); };
  }, [vivo, ler]);

  if (!p) return <div><button onClick={onVoltar} className="text-xs text-muted hover:text-accent">← Voltar</button><div className="mt-3"><Notice msg={msg} /></div></div>;
  const secret = p.acao === "secret";
  const pendente = p.status === "pendente";
  const linhas = p.linhas ?? [];
  const removidas = linhas.filter((l) => l.t === "-").length, adicionadas = linhas.filter((l) => l.t === "+").length;
  const aprovar = () => run(async () => {
    try {
      receber(await api<Proposta>(`devops/propostas/${p.id}/aprovar`, { method: "POST", body: JSON.stringify({ hash: p.hash, clusterId: p.clusterId, confirmarParar: confirmo, ...(secret ? { senha } : {}) }) }));
    } finally {
      setSenha("");
      ler();
    }
  });
  const recusar = () => run(async () => receber(await api<Proposta>(`devops/propostas/${p.id}/recusar`, { method: "POST" })));
  const desfazer = () => run(async () => onProposta((await api<Proposta>(`devops/propostas/${p.id}/desfazer`, { method: "POST" })).id));
  const reiniciar = (dep: string) => run(async () => onProposta((await propor(p.clusterId, "reiniciar", p.namespace, dep, {})).id));
  const checagens: [boolean, string][] = [
    [true, `Só o que foi pedido muda: ${(p.caminhos ?? []).slice(0, 4).join(", ")}`],
    [true, "Dry-run no servidor passou"],
    [p.status !== "conflito", `resourceVersion ${p.resourceVersion} (conferido de novo ao aplicar)`],
    ...(pendente ? [[!!p.janelaAberta && !!p.escritaLiberada, p.janelaAberta && p.escritaLiberada ? `Janela aberta e escrita liberada em ${p.namespace}` : "Janela fechada ou escrita não liberada"] as [boolean, string]] : []),
  ];

  return (
    <div className="mx-auto max-w-6xl">
      <button onClick={onVoltar} className="mb-2 text-xs text-muted hover:text-accent">← Voltar</button>
      <div className="flex flex-wrap items-center gap-3">
        <h1 className="font-display text-xl font-semibold">Proposta #{p.id} · {p.resumo}</h1>
        <Badge tone={STATUS[p.status]?.tom ?? "neutral"}>{STATUS[p.status]?.r ?? p.status}{pendente && secret ? " · só no painel" : ""}</Badge>
        {pendente && <span className="font-mono text-[11px] text-faint">expira em {relogio(resta)}</span>}
      </div>
      <div className="mt-2 break-all font-mono text-[11px] text-faint">
        {p.cluster} ({p.ambiente}) · {p.namespace}/{p.recurso} · pedida pelo {p.origem} ({p.pedidaPor}) em {fmt(p.criadaEm)}
        {p.decididoPor ? ` · decidida por ${p.decididoPor} via ${p.canal}` : ""}{p.desfazId ? ` · desfaz a #${p.desfazId}` : ""}
      </div>
      {p.parar && <div className="mt-3 rounded-lg border border-danger bg-[color-mix(in_srgb,var(--color-danger)_12%,transparent)] px-3 py-2 text-sm font-semibold text-danger">⚠️ Escalar para 0: isso para o serviço.</div>}
      {(p.rollout || p.detalhe) && (
        <div className={`mt-3 rounded-lg px-3 py-2 text-sm ${p.status === "aplicada" && p.rollout !== "falhou" ? "bg-accent-soft text-accent" : "bg-raised text-warn"}`}>
          {[p.rollout ? ROLLOUT[p.rollout] : "", p.rolloutDetalhe, p.detalhe].filter(Boolean).join(" · ")}
          {p.rollout === "falhou" && " (não há rollback automático)"}
        </div>
      )}
      <div className="mt-3"><Notice msg={msg} onClose={() => setMsg(null)} /></div>

      <div className="mt-3 grid gap-4 lg:grid-cols-[1fr_360px]">
        <Card title={`Comparador de alterações · ${p.recurso}${secret ? " (mascarado)" : ""}`}
          actions={<div className="flex gap-1"><Button size="sm" variant={lado ? "ghost" : "outline"} onClick={() => setLado(false)}>Unificado</Button><Button size="sm" variant={lado ? "outline" : "ghost"} onClick={() => setLado(true)}>Lado a lado</Button></div>}>
          <Diff linhas={linhas} lado={lado} />
          <div className="mt-3 font-mono text-[11px] text-muted">
            {secret ? `${adicionadas} chave(s) alterada(s), nenhuma criada ou removida` : `${removidas} linha(s) removida(s) · ${adicionadas} linha(s) adicionada(s) · nada mais muda`}
          </div>
          {p.tipo !== "deployments" && (
            <div className="mt-3 rounded-lg bg-[color-mix(in_srgb,var(--color-warn)_15%,transparent)] px-3 py-2 text-xs leading-5 text-warn">
              Alterar {secret ? "um Secret" : "um ConfigMap"} não reinicia os pods. Quem usa: {p.quemUsa?.length ? p.quemUsa.map((d) => `deployment/${d}`).join(", ") : "nenhum Deployment visto agora"}.
              {p.status === "aplicada" && p.quemUsa?.length
                ? <div className="mt-2 flex flex-wrap gap-2">{p.quemUsa.map((d) => <Button key={d} size="sm" variant="outline" disabled={busy} onClick={() => reiniciar(d)}>Propor reinício de {d}</Button>)}</div>
                : " Depois de aplicar, dá para propor o reinício em separado."}
            </div>
          )}
        </Card>

        <div className="space-y-4">
          <Card title="Verificações">
            {checagens.map(([ok, r], i) => (
              <div key={i} className={`flex gap-2.5 py-2 text-[12.5px] text-muted ${i ? "border-t border-line" : ""}`}><b className={ok ? "text-accent" : "text-danger"}>{ok ? "✓" : "✕"}</b><span className="break-all">{r}</span></div>
            ))}
          </Card>
          <Card title="Esta aprovação vale para">
            {[["Cluster", p.cluster], ["Recurso", `${p.namespace}/${p.recurso}`], ["Hash do diff", `${p.hash.slice(0, 4)}…${p.hash.slice(-4)}`], ["Uso", "único · 5 min"]].map(([r, v], i) => (
              <div key={r} className={`flex justify-between gap-3 py-2 text-[12.5px] text-muted ${i ? "border-t border-line" : ""}`}><span>{r}</span><b className="break-all text-right font-mono text-xs text-ink">{v}</b></div>
            ))}
            {pendente && (
              <>
                {secret && <p className="mt-3 text-xs text-warn md:hidden">Edição de Secret só é aprovada no computador.</p>}
                <div className={secret ? "hidden md:block" : ""}>
                  {secret && (
                    <Field label="Sua senha do Geomis" className="mt-3">
                      <input className={inputCls} type="password" autoComplete="new-password" maxLength={72} value={senha} onChange={(e) => setSenha(e.target.value)} />
                    </Field>
                  )}
                  {p.parar && <label className="mt-3 flex items-start gap-2 text-xs text-danger"><input type="checkbox" checked={confirmo} onChange={(e) => setConfirmo(e.target.checked)} /> Confirmo: isso para o serviço.</label>}
                  <Button className="mt-4 w-full" disabled={busy || resta === 0 || (secret && !senha) || (p.parar && !confirmo)} onClick={aprovar}>{secret ? "Aprovar com senha e aplicar" : "Aprovar e aplicar"}</Button>
                </div>
                <Button className="mt-2 w-full" variant="outline" disabled={busy} onClick={recusar}>Recusar</Button>
                <p className="mt-3 font-mono text-[11px] text-faint">{secret ? "Sem aprovação pelo WhatsApp. O valor não é gravado nem entra no histórico." : `Também pelo WhatsApp: /aprovar-acao ${p.id}${p.parar ? " parar" : ""}`}</p>
              </>
            )}
            {p.podeDesfazer && <Button className="mt-4 w-full" variant="outline" disabled={busy} onClick={desfazer}>Desfazer (cria nova proposta)</Button>}
          </Card>
        </div>
      </div>
    </div>
  );
}

// ================================================================== Propostas e Histórico

export function PropostasLista({ historico, onVoltar, onTrocar, onProposta }: {
  historico: boolean; onVoltar: () => void; onTrocar: (historico: boolean) => void; onProposta: (id: number) => void;
}) {
  const [lista, setLista] = useState<Proposta[] | null>(null);
  const { busy, msg, setMsg, run } = useAction();
  const ler = useCallback(() => api<Proposta[]>(`devops/propostas?historico=${historico}`).then(setLista).catch((e) => setMsg({ kind: "err", text: (e as Error).message })), [historico, setMsg]);
  useEffect(() => {
    setLista(null); ler();
    const t = window.setInterval(() => { if (!document.hidden) ler(); }, 5000);
    return () => window.clearInterval(t);
  }, [ler]);
  const desfazer = (id: number) => run(async () => onProposta((await api<Proposta>(`devops/propostas/${id}/desfazer`, { method: "POST" })).id));
  return (
    <div>
      <button onClick={onVoltar} className="mb-2 text-xs text-muted hover:text-accent">← Clusters</button>
      <div className="mb-3 flex flex-wrap items-center gap-2">
        <h1 className="font-display text-2xl font-semibold">{historico ? "Histórico" : "Propostas"}</h1>
        <span className="flex-1" />
        <Button size="sm" variant={historico ? "ghost" : "outline"} onClick={() => onTrocar(false)}>Pendentes</Button>
        <Button size="sm" variant={historico ? "outline" : "ghost"} onClick={() => onTrocar(true)}>Histórico</Button>
      </div>
      <Notice msg={msg} onClose={() => setMsg(null)} />
      {lista && lista.length === 0 && <Empty>{historico ? "Nada no histórico ainda." : "Nenhuma proposta aguardando."}</Empty>}
      <ul className="space-y-2">
        {(lista ?? []).map((p) => (
          <li key={p.id} className="rounded-xl border border-line bg-panel p-3">
            <div className="flex flex-wrap items-center gap-2">
              <button className="min-w-0 text-left text-sm font-semibold hover:text-accent" onClick={() => onProposta(p.id)}>#{p.id} · {p.resumo}</button>
              <Badge tone={STATUS[p.status]?.tom ?? "neutral"}>{STATUS[p.status]?.r ?? p.status}</Badge>
              <span className="flex-1" />
              {p.podeDesfazer && <Button size="sm" variant="outline" disabled={busy} onClick={() => desfazer(p.id)}>Desfazer</Button>}
              <Button size="sm" variant="ghost" onClick={() => onProposta(p.id)}>{p.status === "pendente" ? "Ver e aprovar" : "Ver diff"}</Button>
            </div>
            <div className="mt-1 break-all font-mono text-[11px] text-faint">
              {p.cluster} · {p.namespace}/{p.recurso} · pedida pelo {p.origem} ({p.pedidaPor}) · {fmt(p.criadaEm)}
              {p.decididoPor ? ` · ${p.decididoPor} via ${p.canal}${p.decididaEm ? ` em ${fmt(p.decididaEm)}` : ""}` : ""} · hash {p.hash.slice(0, 8)}
              {p.rollout ? ` · ${ROLLOUT[p.rollout]}` : ""}{p.detalhe ? ` · ${p.detalhe}` : ""}
            </div>
          </li>
        ))}
      </ul>
    </div>
  );
}
