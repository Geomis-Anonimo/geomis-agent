"use client";

import { useCallback, useEffect, useMemo, useState } from "react";
import { api, COLUNAS, fmt, type DocEntry, type Empresa, type Prioridade, type Projeto, type Squad, type StatusTarefa, type Tarefa } from "@/lib/api";
import { loadLocal, saveLocal, useOpenLink, useShareContext } from "@/lib/workspace";
import { Badge, Button, Empty, Field, Modal, Notice, ViewHeader, inputCls, useAction } from "@/components/ui";
import { Icon } from "@/components/icons";

const pick = "rounded-lg border border-line bg-ground px-2 py-1.5 text-sm outline-none focus:border-accent";
const PRIO_TONE: Record<Prioridade, "neutral" | "accent" | "warn" | "danger"> = { BAIXA: "neutral", MEDIA: "accent", ALTA: "warn", URGENTE: "danger" };

export function TarefasView() {
  const [empresas, setEmpresas] = useState<Empresa[]>([]);
  const [empresaKey, setEmpresaKey] = useState<string>(() => loadLocal<string>("geomis_empresa", "")); // "" = todas, "sem" = sem empresa
  const [squads, setSquads] = useState<Squad[]>([]);
  const [squadId, setSquadId] = useState<number | null>(() => loadLocal<number | null>("geomis_squad", null));
  const [projetos, setProjetos] = useState<Projeto[]>([]);
  const [projetoId, setProjetoId] = useState<string>("");
  const [tarefas, setTarefas] = useState<Tarefa[]>([]);
  const [busca, setBusca] = useState("");
  const [editing, setEditing] = useState<Tarefa | { status: StatusTarefa } | null>(null);
  const [manage, setManage] = useState(false);
  const [dragId, setDragId] = useState<number | null>(null);
  const [focoId, setFocoId] = useState<number | null>(null); // tarefa clicada: vai inteira para o contexto do chat
  const { busy, msg, setMsg, run } = useAction();
  const openLink = useOpenLink();

  const loadSquads = useCallback(async () => {
    const [e, s] = await Promise.all([api<Empresa[]>("empresas"), api<Squad[]>("squads")]);
    setEmpresas(e);
    setSquads(s);
  }, []);

  // Empresa → times visíveis no seletor de time
  const visiveis = useMemo(() => squads.filter((s) =>
    empresaKey === "" ? true : empresaKey === "sem" ? s.empresaId === null : String(s.empresaId) === empresaKey), [squads, empresaKey]);
  useEffect(() => {
    if (empresaKey && empresaKey !== "sem" && empresas.length && !empresas.some((e) => String(e.id) === empresaKey)) setEmpresaKey("");
  }, [empresas, empresaKey]);
  useEffect(() => {
    setSquadId((cur) => (cur && visiveis.some((x) => x.id === cur) ? cur : visiveis[0]?.id ?? null));
  }, [visiveis]);
  useEffect(() => { saveLocal("geomis_empresa", empresaKey); }, [empresaKey]);

  const loadBoard = useCallback(async () => {
    if (!squadId) { setTarefas([]); setProjetos([]); return; }
    const q = new URLSearchParams({ squadId: String(squadId) });
    if (projetoId) q.set("projetoId", projetoId);
    if (busca.trim()) q.set("busca", busca.trim());
    const [t, p] = await Promise.all([api<Tarefa[]>(`tarefas?${q}`), api<Projeto[]>(`projetos?squadId=${squadId}`)]);
    setTarefas(t);
    setProjetos(p);
  }, [squadId, projetoId, busca]);

  useEffect(() => { loadSquads().catch((e: Error) => setMsg({ kind: "err", text: e.message })); }, [loadSquads, setMsg]);
  useEffect(() => { if (squadId) saveLocal("geomis_squad", squadId); loadBoard().catch((e: Error) => setMsg({ kind: "err", text: e.message })); }, [loadBoard, squadId, setMsg]);

  const squad = squads.find((s) => s.id === squadId);
  const empresa = empresas.find((e) => e.id === squad?.empresaId);
  const byCol = useMemo(() => {
    const m: Record<StatusTarefa, Tarefa[]> = { A_FAZER: [], FAZENDO: [], BLOQUEADO: [], FEITO: [] };
    for (const t of tarefas) m[t.status].push(t);
    for (const k of Object.keys(m) as StatusTarefa[]) m[k].sort((a, b) => a.ordem - b.ordem);
    return m;
  }, [tarefas]);

  const foco = tarefas.find((t) => t.id === focoId) ?? null;

  useShareContext(
    `Tarefas${squad ? ` · ${empresa ? `${empresa.nome} › ` : ""}${squad.nome}` : ""}${foco ? ` · #${foco.id}` : ""}`,
    squad
      ? (foco ? `${detalhe(foco, projetos)}\n\n` : "")
        + `Board do time ${squad.nome}${empresa ? ` (empresa ${empresa.nome})` : ""}${squad.pasta ? ` · pasta em Documentos: ${squad.pasta}` : ""}:\n`
        + COLUNAS.map((c) => `${c.label}:\n${byCol[c.status].slice(0, 30).map((t) => `  #${t.id} [${t.prioridade}] ${t.titulo}${t.motivoBloqueio ? ` (bloqueio: ${t.motivoBloqueio})` : ""}${t.link ? ` · ${t.link}` : ""}`).join("\n") || "  —"}`).join("\n")
      : squads.length === 0 ? "Nenhum time (squad) cadastrado: o board está vazio. Os times vêm das pastas de Documentos (empresa/time) ou são criados aqui ou pelo agente (criar_squad, criar_projeto)." : "",
  );

  async function move(id: number, status: StatusTarefa, antesDeId: number | null) {
    const t = tarefas.find((x) => x.id === id);
    if (!t) return;
    let motivo: string | null = null;
    if (status === "BLOQUEADO" && t.status !== "BLOQUEADO") {
      motivo = prompt("Motivo do bloqueio:")?.trim() ?? "";
      if (!motivo) return;
    }
    await run(async () => {
      await api(`tarefas/${id}/mover`, { method: "POST", body: JSON.stringify({ status, antesDeId, motivoBloqueio: motivo }) });
      await loadBoard();
    });
  }

  return (
    <div className="flex h-full min-h-0 flex-col">
      <ViewHeader
        title="Tarefas"
        actions={
          squads.length === 0 ? (
            <Button size="sm" variant="outline" onClick={() => setManage(true)}>Times e projetos</Button>
          ) : <>
            {empresas.length > 0 && (
              <select value={empresaKey} onChange={(e) => { setEmpresaKey(e.target.value); setProjetoId(""); }} className={`${pick} max-w-40`} aria-label="Empresa">
                <option value="">Todas as empresas</option>
                {empresas.map((e) => <option key={e.id} value={e.id}>{e.nome}</option>)}
                {squads.some((s) => s.empresaId === null) && <option value="sem">Sem empresa</option>}
              </select>
            )}
            <select value={squadId ?? ""} onChange={(e) => { setSquadId(Number(e.target.value)); setProjetoId(""); }} className={`${pick} max-w-40`} aria-label="Time">
              {visiveis.map((s) => (
                <option key={s.id} value={s.id}>
                  {empresaKey === "" && s.empresaId !== null ? `${empresas.find((e) => e.id === s.empresaId)?.nome ?? "?"} › ` : ""}{s.nome}
                </option>
              ))}
            </select>
            <select value={projetoId} onChange={(e) => setProjetoId(e.target.value)} className={`${pick} max-w-44`} aria-label="Projeto">
              <option value="">Todos os projetos</option>
              <option value="0">Sem projeto</option>
              {projetos.map((p) => <option key={p.id} value={p.id}>{p.nome}</option>)}
            </select>
            <input value={busca} onChange={(e) => setBusca(e.target.value)} placeholder="Buscar…" maxLength={100} className={`${pick} w-32`} />
            <Button size="sm" variant="outline" onClick={() => setManage(true)}>Times e projetos</Button>
          </>
        }
      />
      <div className="mb-3"><Notice msg={msg} onClose={() => setMsg(null)} /></div>
      {foco ? (
        <div className="mb-3 flex items-center gap-2 rounded-lg border border-accent/40 bg-accent/10 px-3 py-2 text-sm">
          <Icon name="chat" className="h-4 w-4 shrink-0 text-accent" />
          <span className="min-w-0 flex-1 truncate">No contexto do chat: <b>#{foco.id}</b> {foco.titulo}</span>
          {foco.link && <Button size="sm" variant="ghost" onClick={() => openLink(foco.link!)}>Abrir {/^https?:/i.test(foco.link) ? "link" : "documento"}</Button>}
          <Button size="sm" variant="ghost" onClick={() => setEditing(foco)}>Editar</Button>
          <button onClick={() => setFocoId(null)} className="text-lg leading-none text-muted hover:text-ink" aria-label="Tirar a tarefa do contexto">×</button>
        </div>
      ) : squads.length > 0 && (
        <p className="mb-2 text-[11px] text-faint">Clique numa tarefa para levá-la ao chat com todos os detalhes.</p>
      )}

      {squads.length === 0 ? (
        <Empty>
          <span className="block">Ainda não há time. O board segue as pastas de Documentos: <b>Empresa/time/projects/projeto</b>.</span>
          <span className="mt-1 block">Crie as pastas em Documentos (aparecem aqui sozinhas), crie o time aqui ou peça no chat.</span>
          <span className="mt-3 block"><Button size="sm" onClick={() => setManage(true)}>Times e projetos</Button></span>
        </Empty>
      ) : (
        <div className="thin-scroll grid min-h-0 flex-1 auto-cols-[minmax(220px,1fr)] grid-flow-col gap-3 overflow-x-auto pb-2">
          {COLUNAS.map((col) => (
            <div
              key={col.status}
              onDragOver={(e) => e.preventDefault()}
              onDrop={(e) => { e.preventDefault(); if (dragId) move(dragId, col.status, null); setDragId(null); }}
              className="flex min-h-40 flex-col rounded-xl border border-line bg-raised/60"
            >
              <div className="flex items-center justify-between px-3 py-2">
                <span className="text-xs font-semibold uppercase tracking-wide text-muted">{col.label}</span>
                <span className="flex items-center gap-1">
                  <Badge>{byCol[col.status].length}</Badge>
                  <button onClick={() => setEditing({ status: col.status })} className="rounded p-0.5 text-muted hover:bg-panel hover:text-ink" aria-label={`Nova tarefa em ${col.label}`}>
                    <Icon name="plus" className="h-3.5 w-3.5" />
                  </button>
                </span>
              </div>
              <div className="thin-scroll flex-1 space-y-2 overflow-y-auto px-2 pb-2">
                {byCol[col.status].map((t) => (
                  <article
                    key={t.id}
                    draggable
                    onDragStart={() => setDragId(t.id)}
                    onDragEnd={() => setDragId(null)}
                    onDragOver={(e) => e.preventDefault()}
                    onDrop={(e) => { e.preventDefault(); e.stopPropagation(); if (dragId && dragId !== t.id) move(dragId, col.status, t.id); setDragId(null); }}
                    onClick={() => setFocoId((cur) => (cur === t.id ? null : t.id))}
                    onDoubleClick={() => setEditing(t)}
                    title="Clique para levar ao chat · duplo clique para editar"
                    aria-pressed={focoId === t.id}
                    className={`group cursor-pointer rounded-lg border bg-panel p-2.5 text-sm shadow-sm transition hover:border-accent ${focoId === t.id ? "border-accent ring-2 ring-accent/40" : "border-line"} ${dragId === t.id ? "opacity-40" : ""} ${busy ? "pointer-events-none" : ""}`}
                  >
                    <div className="flex items-start justify-between gap-1">
                      <p className="leading-snug">{t.titulo}</p>
                      <button onClick={(e) => { e.stopPropagation(); setEditing(t); }} aria-label={`Editar tarefa #${t.id}`}
                        className="shrink-0 rounded p-0.5 text-faint opacity-60 hover:bg-raised hover:text-ink group-hover:opacity-100">
                        <Icon name="edit" className="h-3.5 w-3.5" />
                      </button>
                    </div>
                    <div className="mt-1.5 flex flex-wrap items-center gap-1">
                      <Badge tone={PRIO_TONE[t.prioridade]}>{t.prioridade.toLowerCase()}</Badge>
                      {t.projetoNome && <span className="max-w-full truncate text-[11px] text-faint">{t.projetoNome}</span>}
                      {t.tags.map((g) => <span key={g} className="text-[11px] text-accent">#{g}</span>)}
                    </div>
                    {t.motivoBloqueio && <p className="mt-1.5 text-[11px] text-warn">⛔ {t.motivoBloqueio}</p>}
                    {t.link && (
                      <button onClick={(e) => { e.stopPropagation(); openLink(t.link!); }} title={t.link}
                        className="mt-1.5 block max-w-full truncate text-left text-[11px] text-accent hover:underline">
                        {/^https?:/i.test(t.link) ? "🔗" : "📄"} {t.link.split("/").pop()}
                      </button>
                    )}
                  </article>
                ))}
              </div>
            </div>
          ))}
        </div>
      )}

      {editing && squadId && (
        <TarefaForm
          squadId={squadId}
          projetos={projetos}
          initial={"id" in editing ? editing : null}
          status={"id" in editing ? editing.status : editing.status}
          onClose={() => setEditing(null)}
          onSaved={async (text) => { setEditing(null); setMsg({ kind: "ok", text }); await loadBoard(); await loadSquads(); }}
        />
      )}
      {manage && <ManageSquads squads={squads} empresas={empresas} onClose={() => setManage(false)} onChanged={async () => { await loadSquads(); await loadBoard(); }} />}
    </div>
  );
}

/** Tarefa completa para o contexto do chat (a descrição é cortada para caber no limite do contexto). */
function detalhe(t: Tarefa, projetos: Projeto[]): string {
  const doc = projetos.find((p) => p.id === t.projetoId)?.contextoMd;
  const col = COLUNAS.find((c) => c.status === t.status)?.label ?? t.status;
  return [
    `Tarefa selecionada: #${t.id} ${t.titulo}`,
    `Coluna: ${col} · Prioridade: ${t.prioridade.toLowerCase()}${t.projetoNome ? ` · Projeto: ${t.projetoNome}` : ""}`,
    t.tags.length ? `Tags: ${t.tags.map((g) => `#${g}`).join(" ")}` : "",
    t.motivoBloqueio ? `Bloqueio: ${t.motivoBloqueio}` : "",
    t.link ? `Link: ${t.link}` : "",
    doc ? `Documento do projeto: ${doc} (leia com ler_doc)` : "",
    `Criada em ${fmt(t.criadaEm)} · atualizada em ${fmt(t.atualizadaEm)}${t.concluidaEm ? ` · concluída em ${fmt(t.concluidaEm)}` : ""}`,
    t.descricao ? `Descrição:\n${t.descricao.length > 3000 ? `${t.descricao.slice(0, 3000)}…` : t.descricao}` : "Sem descrição.",
  ].filter(Boolean).join("\n");
}

function TarefaForm({ squadId, projetos, initial, status, onClose, onSaved }: {
  squadId: number; projetos: Projeto[]; initial: Tarefa | null; status: StatusTarefa; onClose: () => void; onSaved: (m: string) => void;
}) {
  const [f, setF] = useState({
    titulo: initial?.titulo ?? "", descricao: initial?.descricao ?? "", status: initial?.status ?? status,
    prioridade: initial?.prioridade ?? ("MEDIA" as Prioridade), projetoId: initial?.projetoId ? String(initial.projetoId) : "",
    tags: initial?.tags.join(" ") ?? "", link: initial?.link ?? "", motivoBloqueio: initial?.motivoBloqueio ?? "",
  });
  const { busy, msg, run } = useAction();
  const openLink = useOpenLink();
  // Sugestões do campo Link: os .md de Documentos, os do projeto escolhido primeiro
  const [docs, setDocs] = useState<string[]>([]);
  useEffect(() => {
    api<DocEntry[]>("docs/tree").then((t) => setDocs(t.filter((e) => !e.folder && /\.md$/i.test(e.path)).map((e) => e.path))).catch(() => {});
  }, []);
  const pastaProjeto = projetos.find((p) => String(p.id) === f.projetoId)?.pasta;
  const sugestoes = useMemo(() => {
    if (!pastaProjeto) return docs.slice(0, 500);
    const dentro = docs.filter((p) => p.startsWith(pastaProjeto + "/"));
    return [...dentro, ...docs.filter((p) => !p.startsWith(pastaProjeto + "/"))].slice(0, 500);
  }, [docs, pastaProjeto]);
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement>) => setF({ ...f, [k]: e.target.value });

  function submit(e: React.FormEvent) {
    e.preventDefault();
    const body = JSON.stringify({
      squadId, projetoId: f.projetoId ? Number(f.projetoId) : null, titulo: f.titulo, descricao: f.descricao || null,
      status: f.status, prioridade: f.prioridade, tags: f.tags.split(/[\s,]+/).filter(Boolean), link: f.link || null,
      motivoBloqueio: f.status === "BLOQUEADO" ? f.motivoBloqueio : null,
    });
    run(async () => {
      if (initial) await api(`tarefas/${initial.id}`, { method: "PUT", body });
      else await api("tarefas", { method: "POST", body });
      onSaved(initial ? "Tarefa atualizada." : "Tarefa criada.");
    });
  }

  return (
    <Modal title={initial ? `Tarefa #${initial.id}` : "Nova tarefa"} onClose={onClose}>
      <form onSubmit={submit} className="space-y-3">
        <Field label="Título"><input required maxLength={200} value={f.titulo} onChange={set("titulo")} className={inputCls} /></Field>
        <Field label="Descrição"><textarea rows={4} maxLength={8000} value={f.descricao} onChange={set("descricao")} className={inputCls} /></Field>
        <div className="grid gap-3 sm:grid-cols-3">
          <Field label="Coluna">
            <select value={f.status} onChange={set("status")} className={inputCls}>{COLUNAS.map((c) => <option key={c.status} value={c.status}>{c.label}</option>)}</select>
          </Field>
          <Field label="Prioridade">
            <select value={f.prioridade} onChange={set("prioridade")} className={inputCls}>
              {["BAIXA", "MEDIA", "ALTA", "URGENTE"].map((p) => <option key={p} value={p}>{p.toLowerCase()}</option>)}
            </select>
          </Field>
          <Field label="Projeto">
            <select value={f.projetoId} onChange={set("projetoId")} className={inputCls}>
              <option value="">Sem projeto</option>
              {projetos.filter((p) => !p.arquivado).map((p) => <option key={p.id} value={p.id}>{p.nome}</option>)}
            </select>
          </Field>
        </div>
        {f.status === "BLOQUEADO" && (
          <Field label="Motivo do bloqueio"><input required maxLength={500} value={f.motivoBloqueio} onChange={set("motivoBloqueio")} className={inputCls} /></Field>
        )}
        <div className="grid gap-3 sm:grid-cols-2">
          <Field label="Tags" hint="Separe por espaço"><input value={f.tags} onChange={set("tags")} className={inputCls} /></Field>
          <Field label="Link" hint="URL ou caminho .md dos Documentos (digite para buscar)">
            <div className="flex gap-1">
              <input maxLength={500} value={f.link} onChange={set("link")} list="tarefa-docs" className={inputCls} />
              {f.link.trim() && <Button type="button" size="sm" variant="ghost" onClick={() => openLink(f.link)}>Abrir</Button>}
            </div>
            <datalist id="tarefa-docs">{sugestoes.map((p) => <option key={p} value={p} />)}</datalist>
          </Field>
        </div>
        <Notice msg={msg} />
        <div className="flex items-center justify-between gap-2 pt-1">
          {initial ? (
            <Button type="button" variant="danger" size="sm" disabled={busy}
              onClick={() => confirm("Apagar esta tarefa?") && run(async () => { await api(`tarefas/${initial.id}`, { method: "DELETE" }); onSaved("Tarefa apagada."); })}>
              Apagar
            </Button>
          ) : <span />}
          <div className="flex gap-2">
            <Button type="button" variant="ghost" onClick={onClose}>Cancelar</Button>
            <Button type="submit" disabled={busy}>Salvar</Button>
          </div>
        </div>
      </form>
    </Modal>
  );
}

const daPastaSistema = (pasta: string | null) => !!pasta && pasta.split("/")[0].trim().toLowerCase() === "sistema";

function ManageSquads({ squads, empresas, onClose, onChanged }: { squads: Squad[]; empresas: Empresa[]; onClose: () => void; onChanged: () => Promise<void> }) {
  const [projetos, setProjetos] = useState<Projeto[]>([]);
  const [novoSquad, setNovoSquad] = useState({ slug: "", nome: "" });
  const [novoProjeto, setNovoProjeto] = useState({ squadId: squads[0]?.id ?? 0, slug: "", nome: "", contextoMd: "" });
  // squad criado agora (ou apagado): o formulário de projeto aponta para um squad que existe
  useEffect(() => { setNovoProjeto((n) => (squads.some((s) => s.id === n.squadId) ? n : { ...n, squadId: squads[0]?.id ?? 0 })); }, [squads]);
  const { busy, msg, setMsg, run } = useAction();
  const loadProjetos = useCallback(() => api<Projeto[]>("projetos?incluirArquivados=true").then(setProjetos), []);
  useEffect(() => { loadProjetos().catch(() => {}); }, [loadProjetos]);

  return (
    <Modal title="Times e projetos" onClose={onClose} wide>
      <div className="space-y-5">
        <Notice msg={msg} />
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-line bg-raised/60 px-3 py-2 text-xs text-muted">
          <span>Empresas, times e projetos vêm das pastas de Documentos (<b>Empresa/time/projects/projeto</b>) e se atualizam sozinhos. Pasta que some é arquivada; as tarefas ficam.</span>
          <Button size="sm" variant="outline" disabled={busy} onClick={() => run(async () => {
            const r = await api<{ criados: number; arquivados: number }>("empresas/sincronizar", { method: "POST" });
            await loadProjetos(); await onChanged();
            setMsg({ kind: "ok", text: `Sincronizado: ${r.criados} novos, ${r.arquivados} arquivados.` });
          })}>Sincronizar agora</Button>
        </div>
        <section>
          <h3 className="mb-2 text-sm font-semibold">Times (squads)</h3>
          <ul className="mb-2 divide-y divide-line rounded-lg border border-line">
            {squads.map((s) => (
              <li key={s.id} className="flex items-center justify-between px-3 py-2 text-sm">
                <span>{empresas.find((e) => e.id === s.empresaId)?.nome ? `${empresas.find((e) => e.id === s.empresaId)?.nome} › ` : ""}{s.nome} <span className="font-mono text-[11px] text-faint">{s.slug}</span>{s.pasta && <span className="block truncate text-[11px] text-faint">📁 {s.pasta}</span>}</span>
                {daPastaSistema(s.pasta) ? <Badge>Mantido pelo agente</Badge> : <Button size="sm" variant="ghost" disabled={busy}
                  onClick={() => confirm(`Apagar o squad ${s.nome}? (só funciona sem projetos e tarefas)`) && run(async () => { await api(`squads/${s.id}`, { method: "DELETE" }); await onChanged(); }, "Squad apagado.")}>
                  Apagar
                </Button>}
              </li>
            ))}
          </ul>
          <form className="flex gap-2" onSubmit={(e) => { e.preventDefault(); run(async () => { await api("squads", { method: "POST", body: JSON.stringify({ ...novoSquad, ordem: squads.length }) }); setNovoSquad({ slug: "", nome: "" }); await onChanged(); }, "Squad criado."); }}>
            <input required placeholder="slug (ex.: guardian)" pattern="[a-z0-9_-]{1,60}" value={novoSquad.slug} onChange={(e) => setNovoSquad({ ...novoSquad, slug: e.target.value })} className={inputCls} />
            <input required placeholder="Nome" maxLength={120} value={novoSquad.nome} onChange={(e) => setNovoSquad({ ...novoSquad, nome: e.target.value })} className={inputCls} />
            <Button type="submit" disabled={busy}>Criar</Button>
          </form>
        </section>
        <section>
          <h3 className="mb-2 text-sm font-semibold">Projetos</h3>
          <ul className="mb-2 max-h-56 divide-y divide-line overflow-auto rounded-lg border border-line">
            {projetos.map((p) => (
              <li key={p.id} className="flex items-center justify-between px-3 py-2 text-sm">
                <span>{p.nome} <span className="font-mono text-[11px] text-faint">{squads.find((s) => s.id === p.squadId)?.slug}/{p.slug}</span> {p.arquivado && <Badge>arquivado</Badge>}
                  {p.contextoMd && <span className="block truncate text-[11px] text-faint">📄 {p.contextoMd}</span>}</span>
                <span className="flex gap-1">
                  <Button size="sm" variant="ghost" disabled={busy}
                    onClick={() => run(async () => { await api(`projetos/${p.id}`, { method: "PUT", body: JSON.stringify({ squadId: p.squadId, slug: p.slug, nome: p.nome, descricao: p.descricao, contextoMd: p.contextoMd, arquivado: !p.arquivado }) }); await loadProjetos(); await onChanged(); })}>
                    {p.arquivado ? "Desarquivar" : "Arquivar"}
                  </Button>
                  {!daPastaSistema(p.pasta) && <Button size="sm" variant="ghost" disabled={busy}
                    onClick={() => confirm(`Apagar o projeto ${p.nome}?`) && run(async () => { await api(`projetos/${p.id}`, { method: "DELETE" }); await loadProjetos(); await onChanged(); }, "Projeto apagado.")}>
                    Apagar
                  </Button>}
                </span>
              </li>
            ))}
          </ul>
          <form className="flex flex-wrap gap-2" onSubmit={(e) => { e.preventDefault(); run(async () => { await api("projetos", { method: "POST", body: JSON.stringify({ ...novoProjeto, contextoMd: novoProjeto.contextoMd.trim() || null }) }); setNovoProjeto({ ...novoProjeto, slug: "", nome: "", contextoMd: "" }); await loadProjetos(); await onChanged(); }, "Projeto criado."); }}>
            <select value={novoProjeto.squadId} onChange={(e) => setNovoProjeto({ ...novoProjeto, squadId: Number(e.target.value) })} className={pick}>
              {squads.map((s) => <option key={s.id} value={s.id}>{s.nome}</option>)}
            </select>
            <input required placeholder="slug" pattern="[a-z0-9_-]{1,60}" value={novoProjeto.slug} onChange={(e) => setNovoProjeto({ ...novoProjeto, slug: e.target.value })} className={`${inputCls} w-40`} />
            <input required placeholder="Nome" maxLength={120} value={novoProjeto.nome} onChange={(e) => setNovoProjeto({ ...novoProjeto, nome: e.target.value })} className={`${inputCls} flex-1`} />
            <input placeholder="Documento de contexto (opcional), ex.: GAC/guardian/README.md" maxLength={500} value={novoProjeto.contextoMd}
              onChange={(e) => setNovoProjeto({ ...novoProjeto, contextoMd: e.target.value })} className={`${inputCls} basis-full`} />
            <Button type="submit" disabled={busy || squads.length === 0}>Criar</Button>
          </form>
        </section>
      </div>
    </Modal>
  );
}
