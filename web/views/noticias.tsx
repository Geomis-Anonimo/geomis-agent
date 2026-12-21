"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { api, fmt } from "@/lib/api";
import { useMe } from "@/lib/me";
import { Button, Card, Empty, Field, Modal, Notice, Toggle, ViewHeader, inputCls, useAction } from "@/components/ui";
import { Icon } from "@/components/icons";

/**
 * Módulo Notícias (REGRAS.md 23): lista geral de feeds RSS/Atom, igual para todos. Lida e favorita são de cada usuário.
 * Categorias, fontes, palavras-chave e ajustes: só o admin altera (o backend também confere). Sem HTML do feed na tela:
 * título e resumo são sempre texto; o clique abre o site original.
 */

// ---------- tipos (o que o backend devolve) ----------
type Leitura = "todas" | "nao_lidas" | "favoritas";
type IdiomaSel = "" | "PT" | "EN";
type Item = {
  id: number; titulo: string; resumo: string; link: string; fonteId: number; fonte: string; categoriaId: number; categoria: string;
  idioma: "PT" | "EN"; publicadaEm: string; lida: boolean; favorita: boolean; palavras: string[];
};
type Lista = { itens: Item[]; contagem: Record<string, number>; naoLidas: number };
type Categoria = { id: number; nome: string; ordem: number };
type EstadoFonte = "aguardando" | "ok" | "aviso" | "bloqueado" | "limitado" | "erro";
type Fonte = {
  id: number; nome: string; url: string; categoriaId: number; categoria: string; idioma: "PT" | "EN"; ativa: boolean;
  estado: EstadoFonte; mensagem: string | null; itens: number; ultimaBusca: string | null;
};
type Palavra = { id: number; palavra: string; categoriaId: number | null; categoria: string | null; ativa: boolean; total: number; enviadasHoje: number };
type Ajustes = { hora: string; retencaoDias: number; ativa: boolean; modoAviso: "busca" | "noticia" };
type Resumo = {
  naoLidas: number; categorias: Categoria[]; fontes: Fonte[]; palavras: Palavra[]; fontesAtivas: number; fontesOk: number;
  ultimaBusca: string | null; buscando: boolean; ajustes: Ajustes;
};
type Teste = { ok: boolean; estado: EstadoFonte; itens: number; novas: number; mensagem: string | null };

const ESTADO_TXT: Record<EstadoFonte, string> = {
  aguardando: "Aguardando a primeira busca", ok: "Ok", aviso: "Sem itens", bloqueado: "Bloqueado pelo site", limitado: "Limite de pedidos do site", erro: "Com erro",
};
/** ok = acento, aviso = âmbar, aguardando = apagado; a bolinha sempre vem com o texto no title (a cor não é a única pista). */
const ESTADO_COR: Record<EstadoFonte, string> = {
  ok: "var(--color-accent)", aviso: "var(--color-warn)", bloqueado: "var(--color-warn)", limitado: "var(--color-warn)", erro: "var(--color-danger)", aguardando: "var(--color-faint)",
};

// ---------- formatação ----------
const TZ = "America/Sao_Paulo";
const diaChave = (d: Date) => d.toLocaleDateString("sv-SE", { timeZone: TZ });
const hm = (iso: string) => new Date(iso).toLocaleTimeString("pt-BR", { timeZone: TZ, hour: "2-digit", minute: "2-digit" });
function rotuloDia(chave: string): string {
  const hoje = new Date();
  if (chave === diaChave(hoje)) return "Hoje";
  if (chave === diaChave(new Date(hoje.getTime() - 86_400_000))) return "Ontem";
  const [a, m, d] = chave.split("-").map(Number);
  return new Date(Date.UTC(a, m - 1, d, 12)).toLocaleDateString("pt-BR", { timeZone: "UTC", weekday: "long", day: "2-digit", month: "long" });
}
function quando(iso: string | null): string {
  if (!iso) return "ainda sem busca";
  const dia = rotuloDia(diaChave(new Date(iso))).toLowerCase();
  return `${dia.startsWith("hoje") || dia.startsWith("ontem") ? dia : `em ${fmt(iso).slice(0, 5)}`} ${hm(iso)}`;
}
/** Só abre links http(s): o backend já filtra, aqui é a segunda trava. */
/** "sábado, 19/12" ao lado do rótulo do dia. */
function subDia(chave: string): string {
  const [a, m, d] = chave.split("-").map(Number);
  const sem = new Date(Date.UTC(a, m - 1, d, 12)).toLocaleDateString("pt-BR", { timeZone: "UTC", weekday: "long" });
  return `${sem}, ${String(d).padStart(2, "0")}/${String(m).padStart(2, "0")}`;
}
const linkSeguro = (l: string) => /^https?:\/\//i.test(l);
function avisarContador(n: number) {
  window.dispatchEvent(new CustomEvent("geomis:noticias", { detail: n }));
}

export function NoticiasView() {
  const me = useMe();
  const admin = me?.admin ?? false;
  const [tela, setTela] = useState<"leitura" | "ajustes">("leitura");
  const [leitura, setLeitura] = useState<Leitura>("todas");
  const [categoria, setCategoria] = useState<number | null>(null);
  const [idioma, setIdioma] = useState<IdiomaSel>("");
  const [lista, setLista] = useState<Lista | null>(null);
  const [resumo, setResumo] = useState<Resumo | null>(null);
  const [erro, setErro] = useState<string | null>(null);
  const { busy, msg, setMsg, run } = useAction();
  const buscandoAntes = useRef(false);

  const carregarResumo = useCallback(async () => {
    const r = await api<Resumo>("noticias/resumo");
    setResumo(r);
    avisarContador(r.naoLidas);
    return r;
  }, []);

  const carregarLista = useCallback(async () => {
    const q = new URLSearchParams({ leitura, limit: "200" });
    if (categoria !== null) q.set("categoria", String(categoria));
    if (idioma) q.set("idioma", idioma);
    const l = await api<Lista>(`noticias?${q}`);
    setLista(l);
    avisarContador(l.naoLidas);
  }, [leitura, categoria, idioma]);

  const recarregar = useCallback(async () => {
    try {
      setErro(null);
      await Promise.all([carregarLista(), carregarResumo()]);
    } catch (e) {
      setErro((e as Error).message);
    }
  }, [carregarLista, carregarResumo]);

  useEffect(() => { recarregar(); }, [recarregar]);

  // Enquanto a busca roda, relê o estado; quando termina, atualiza a lista
  useEffect(() => {
    if (!resumo?.buscando) {
      if (buscandoAntes.current) { buscandoAntes.current = false; carregarLista().catch(() => {}); }
      return;
    }
    buscandoAntes.current = true;
    const t = window.setInterval(() => { carregarResumo().catch(() => {}); }, 4000);
    return () => window.clearInterval(t);
  }, [resumo?.buscando, carregarResumo, carregarLista]);

  async function atualizarAgora() {
    const r = await run(() => api("noticias/atualizar", { method: "POST" }), "Busca iniciada. A lista atualiza sozinha quando terminar.");
    if (r) carregarResumo().catch(() => {});
  }

  // ---------- lida e favorita (otimista) ----------
  function aplicar(id: number, mudanca: Partial<Pick<Item, "lida" | "favorita">>) {
    setLista((l) => (l ? { ...l, itens: l.itens.map((i) => (i.id === id ? { ...i, ...mudanca } : i)) } : l));
  }
  async function marcar(item: Item, mudanca: { lida?: boolean; favorita?: boolean }) {
    aplicar(item.id, mudanca);
    try {
      const r = await api<{ naoLidas: number }>(`noticias/${item.id}/estado`, { method: "PUT", body: JSON.stringify(mudanca) });
      avisarContador(r.naoLidas);
      setResumo((s) => (s ? { ...s, naoLidas: r.naoLidas } : s));
    } catch (e) {
      aplicar(item.id, { lida: item.lida, favorita: item.favorita });
      setMsg({ kind: "err", text: (e as Error).message });
    }
  }
  async function todasLidas() {
    const corpo = JSON.stringify({ categoria, idioma: idioma || null });
    const r = await run(() => api<{ naoLidas: number }>("noticias/lidas", { method: "POST", body: corpo }), "Marcadas como lidas.");
    if (r) await recarregar();
  }

  const grupos = useMemo(() => {
    const out: { chave: string; itens: Item[] }[] = [];
    for (const i of lista?.itens ?? []) {
      const chave = diaChave(new Date(i.publicadaEm));
      const g = out[out.length - 1];
      if (g && g.chave === chave) g.itens.push(i); else out.push({ chave, itens: [i] });
    }
    return out;
  }, [lista]);

  if (tela === "ajustes" && resumo) {
    return <AjustesNoticias resumo={resumo} admin={admin} onVoltar={() => { setTela("leitura"); recarregar(); }} onMudou={() => carregarResumo().then(() => undefined)} />;
  }

  const totalChips = Object.values(lista?.contagem ?? {}).reduce((a, b) => a + b, 0);
  const atualizado = resumo
    ? resumo.buscando ? "Buscando agora…" : `Atualizado ${quando(resumo.ultimaBusca)} · ${resumo.fontesOk} de ${resumo.fontesAtivas} fontes`
    : "Carregando…";

  const problemas = (resumo?.fontes ?? []).filter((f) => f.ativa && (f.estado === "bloqueado" || f.estado === "limitado" || f.estado === "erro"));
  const btn = "inline-flex h-7 items-center gap-1.5 rounded-lg border border-line px-3 text-[11px] font-medium text-ink transition hover:border-accent disabled:cursor-not-allowed disabled:opacity-50";

  return (
    <div className="@container">
      {/* Cabeçalho: título, filtro de leitura, estado da busca e ações (REGRAS.md 23) */}
      <div className="mb-3 flex flex-wrap items-center gap-x-3 gap-y-2">
        <h1 className="font-display text-xl font-semibold leading-none tracking-tight">Notícias</h1>
        <Seg label="Filtro de leitura" valor={leitura} onChange={setLeitura}
          opcoes={[["todas", "Todas"], ["nao_lidas", resumo ? `Não lidas ${resumo.naoLidas}` : "Não lidas"], ["favoritas", "Favoritas"]]} />
        <span className="flex-1" />
        <span className="font-mono text-[11px] font-medium text-faint">{atualizado}</span>
        <button className={btn} onClick={todasLidas} disabled={busy || !lista || lista.naoLidas === 0}><Icon name="check" className="h-3.5 w-3.5" /> Marcar todas como lidas</button>
        <button className={btn} onClick={atualizarAgora} disabled={busy || resumo?.buscando}>
          <Icon name="refresh" className={`h-3.5 w-3.5 ${resumo?.buscando ? "animate-spin" : ""}`} /> Atualizar agora
        </button>
        <button className={btn} onClick={() => setTela("ajustes")} disabled={!resumo}><Icon name="config" className="h-3.5 w-3.5" /> Ajustes</button>
      </div>
      <Notice msg={msg} onClose={() => setMsg(null)} />
      {erro && <Notice msg={{ kind: "err", text: erro }} />}

      {/* Categorias (chips que rolam para o lado no celular) e idioma */}
      <div className="mb-3 flex flex-wrap items-center gap-2">
        <div className="thin-scroll -mx-1 flex min-w-0 flex-1 items-center gap-2 overflow-x-auto px-1 pb-1" role="group" aria-label="Categorias">
          <Chip ativo={categoria === null} onClick={() => setCategoria(null)}>Todas <b>{totalChips}</b></Chip>
          {(resumo?.categorias ?? []).map((c) => (
            <Chip key={c.id} ativo={categoria === c.id} onClick={() => setCategoria(categoria === c.id ? null : c.id)}>
              {c.nome} <b>{lista?.contagem[String(c.id)] ?? 0}</b>
            </Chip>
          ))}
          {admin && <NovaCategoria onCriada={() => recarregar()} />}
        </div>
        <Seg label="Idioma" valor={idioma} onChange={setIdioma} opcoes={[["", "PT + EN"], ["PT", "PT"], ["EN", "EN"]]} />
      </div>

      <div className="grid items-start gap-3 @4xl:grid-cols-[minmax(0,1fr)_300px]">
        <div className="min-w-0 overflow-hidden rounded-xl border border-line bg-panel">
          {!lista && !erro && <div className="p-4"><Empty>Carregando notícias…</Empty></div>}
          {lista && lista.itens.length === 0 && (
            <div className="p-4">
              <Empty>
                {leitura === "favoritas" ? "Nenhuma notícia favorita ainda. Toque na estrela de uma notícia para guardá-la."
                  : leitura === "nao_lidas" ? "Tudo lido por aqui."
                  : "Nenhuma notícia guardada ainda. A busca roda todo dia no horário dos Ajustes; use \"Atualizar agora\" para buscar já."}
              </Empty>
            </div>
          )}
          {grupos.map((g) => (
            <section key={g.chave} aria-label={rotuloDia(g.chave)}>
              <h2 className="border-b border-line bg-panel px-4 pb-2 pt-3 text-[11px] font-semibold uppercase leading-none tracking-[0.07em] text-muted">
                {rotuloDia(g.chave)}
                <span className="ml-2 font-mono text-[11px] font-medium normal-case tracking-normal text-faint">{subDia(g.chave)} · {g.itens.length} {g.itens.length === 1 ? "notícia" : "notícias"}</span>
              </h2>
              <ul>
                {g.itens.map((i) => <Noticia key={i.id} item={i} onMarcar={(m) => marcar(i, m)} />)}
              </ul>
            </section>
          ))}
        </div>

        <aside className="space-y-3">
          <section className="rounded-xl border border-line bg-raised px-4 py-3.5">
            <div className="flex items-center justify-between gap-2">
              <h4 className="text-[11px] font-semibold uppercase leading-none tracking-[0.07em] text-muted">Suas palavras-chave</h4>
              {resumo && <span className="font-mono text-[11px] text-faint">{resumo.palavras.reduce((a, p) => a + p.enviadasHoje, 0)} enviadas hoje</span>}
            </div>
            {!resumo || resumo.palavras.length === 0 ? (
              <p className="mt-3 text-xs text-faint">{admin ? "Nenhuma palavra ainda. Cadastre em Ajustes para ser avisado no WhatsApp." : "Nenhuma palavra cadastrada."}</p>
            ) : (
              <ul className="mt-3 flex flex-wrap gap-1.5">
                {resumo.palavras.map((p) => (
                  <li key={p.id} className={`inline-flex h-6 items-center gap-1.5 rounded-full bg-accent-soft px-2.5 text-xs font-semibold text-accent ${p.ativa ? "" : "opacity-50"}`}
                    title={p.categoria ? `Só em ${p.categoria}` : "Todas as categorias"}>
                    {p.palavra}
                    <b className="font-mono text-[11px] font-medium">{p.total}</b>
                  </li>
                ))}
              </ul>
            )}
          </section>
          <section className="rounded-xl border border-line bg-raised px-4 py-3.5">
            <h4 className="text-[11px] font-semibold uppercase leading-none tracking-[0.07em] text-muted">Fontes · busca das {resumo?.ajustes.hora ?? "06:00"}</h4>
            {!resumo ? <p className="mt-3 text-xs text-faint">Carregando…</p> : (
              <ul className="mt-2">
                {resumo.fontes.filter((f) => f.ativa).map((f) => {
                  const aviso = f.estado === "bloqueado" || f.estado === "limitado" || f.estado === "erro";
                  return (
                    <li key={f.id} className="flex h-[30px] items-center gap-2.5 text-[12.5px] text-muted" title={f.mensagem ?? ESTADO_TXT[f.estado]}>
                      <i aria-hidden="true" className="h-[7px] w-[7px] shrink-0 rounded-full" style={{ background: ESTADO_COR[f.estado], boxShadow: f.estado === "aguardando" ? "none" : `0 0 6px ${ESTADO_COR[f.estado]}` }} />
                      <span className="min-w-0 flex-1 truncate">{f.nome}</span>
                      <span className="sr-only">{ESTADO_TXT[f.estado]}</span>
                      <b className={`shrink-0 font-mono text-[11px] font-medium ${aviso ? "text-warn" : "text-faint"}`}>{f.estado === "ok" || f.estado === "aviso" ? f.itens : aviso ? ESTADO_CURTO[f.estado] : "—"}</b>
                    </li>
                  );
                })}
                {resumo.fontes.every((f) => !f.ativa) && <li className="text-xs text-faint">Nenhuma fonte ativa.</li>}
              </ul>
            )}
            {problemas.length > 0 && (
              <p className="mt-2 rounded-lg bg-[color-mix(in_srgb,var(--color-warn)_14%,var(--color-panel))] px-2.5 py-2 text-[11px] leading-snug text-warn">
                {problemas.map((f) => `${f.nome}: ${ESTADO_TXT[f.estado].toLowerCase()}`).join(" · ")}. As outras fontes seguem normalmente.
              </p>
            )}
          </section>
        </aside>
      </div>
    </div>
  );
}

const ESTADO_CURTO: Record<EstadoFonte, string> = { aguardando: "—", ok: "ok", aviso: "0", bloqueado: "bloqueado", limitado: "limitado", erro: "erro" };

/** Seletor segmentado (mesmo visual da referência). */
function Seg<T extends string>({ label, valor, onChange, opcoes }: { label: string; valor: T; onChange: (v: T) => void; opcoes: readonly (readonly [T, string])[] }) {
  return (
    <div role="group" aria-label={label} className="inline-flex rounded-lg border border-line bg-raised p-[3px]">
      {opcoes.map(([v, t]) => (
        <button key={v} onClick={() => onChange(v)} aria-pressed={valor === v}
          className={`rounded-md px-2.5 py-[5px] text-[12.5px] transition ${valor === v ? "bg-panel text-ink shadow-[0_1px_2px_rgba(0,0,0,.25)]" : "text-muted hover:text-ink"}`}>
          {t}
        </button>
      ))}
    </div>
  );
}

function Chip({ ativo, onClick, tracejado, children }: { ativo: boolean; onClick: () => void; tracejado?: boolean; children: React.ReactNode }) {
  return (
    <button onClick={onClick} aria-pressed={ativo}
      className={`inline-flex h-[30px] shrink-0 items-center gap-[7px] whitespace-nowrap rounded-full border px-3 text-[12.5px] transition [&>b]:font-mono [&>b]:text-[11px] [&>b]:font-medium ${
        ativo ? "border-transparent bg-accent-soft text-accent" : `border-line text-muted hover:border-accent hover:text-ink [&>b]:text-faint ${tracejado ? "border-dashed" : ""}`}`}>
      {children}
    </button>
  );
}

function NovaCategoria({ onCriada }: { onCriada: () => void }) {
  const [aberta, setAberta] = useState(false);
  const [nome, setNome] = useState("");
  const { busy, msg, run } = useAction();
  if (!aberta) return <Chip ativo={false} tracejado onClick={() => setAberta(true)}>+ categoria</Chip>;
  async function criar(e: React.FormEvent) {
    e.preventDefault();
    const r = await run(() => api("noticias/categorias", { method: "POST", body: JSON.stringify({ nome }) }));
    if (r) { setNome(""); setAberta(false); onCriada(); }
  }
  return (
    <form onSubmit={criar} className="flex shrink-0 items-center gap-1.5">
      <input autoFocus value={nome} onChange={(e) => setNome(e.target.value)} maxLength={40} placeholder="Nome da categoria" aria-label="Nome da categoria" className={`${inputCls} !w-40 !py-1 text-xs`} />
      <Button size="sm" type="submit" disabled={busy || !nome.trim()}>Criar</Button>
      <Button size="sm" variant="ghost" type="button" onClick={() => setAberta(false)}>Cancelar</Button>
      {msg?.kind === "err" && <span role="alert" className="text-xs text-danger">{msg.text}</span>}
    </form>
  );
}

function Noticia({ item, onMarcar }: { item: Item; onMarcar: (m: { lida?: boolean; favorita?: boolean }) => void }) {
  const destaque = item.palavras.length > 0;
  const titulo = linkSeguro(item.link) ? (
    <a href={item.link} target="_blank" rel="noopener noreferrer" onClick={() => { if (!item.lida) onMarcar({ lida: true }); }}
      className={`text-[15px] leading-[1.3] hover:text-accent hover:underline ${item.lida ? "font-medium text-muted" : "font-semibold text-ink"}`}>
      {item.titulo}
    </a>
  ) : <span className="text-[15px] font-semibold">{item.titulo}</span>;
  const badge = "inline-flex items-center rounded-full border border-line bg-raised px-2 py-0.5 text-[11px] font-semibold text-muted";
  return (
    <li className={`relative border-b border-line bg-panel py-4 pl-[38px] pr-4 pb-3.5 last:border-b-0 ${destaque ? "shadow-[inset_3px_0_0_var(--color-accent)]" : ""}`}>
      <button onClick={() => onMarcar({ lida: !item.lida })} aria-label={item.lida ? "Marcar como não lida" : "Marcar como lida"} title={item.lida ? "Marcar como não lida" : "Marcar como lida"}
        className="absolute left-[10px] top-4 flex h-5 w-5 items-center justify-center">
        <span className={`h-2 w-2 rounded-full ${item.lida ? "border border-faint" : "bg-accent shadow-[0_0_8px_var(--color-accent)]"}`} />
      </button>
      <div className="flex items-center gap-2 font-mono text-[11px] font-medium text-faint">
        <b className="min-w-0 truncate font-sans text-xs font-semibold text-muted">{item.fonte}</b>
        <span className="shrink-0">{hm(item.publicadaEm)}</span>
        <button onClick={() => onMarcar({ favorita: !item.favorita })} aria-pressed={item.favorita} aria-label={item.favorita ? "Remover dos favoritos" : "Favoritar"} title={item.favorita ? "Remover dos favoritos" : "Favoritar"}
          className={`ml-auto shrink-0 rounded px-1 text-sm leading-none transition ${item.favorita ? "text-warn" : "text-faint hover:text-ink"}`}>
          <span aria-hidden="true">{item.favorita ? "★" : "☆"}</span>
        </button>
      </div>
      <h3 className="mb-1 mt-1.5">{titulo}</h3>
      {item.resumo && <p className="text-[12.5px] leading-normal text-muted">{item.resumo}</p>}
      <div className="mt-2 flex flex-wrap items-center gap-1.5">
        <span className={badge}>{item.categoria}</span>
        <span className={`${badge} font-mono font-medium`}>{item.idioma}</span>
        {item.palavras.map((p) => <span key={p} className="inline-flex items-center rounded-full bg-accent-soft px-2 py-0.5 text-[11px] font-semibold text-accent">palavra: {p}</span>)}
      </div>
    </li>
  );
}

// ---------- Ajustes ----------

function AjustesNoticias({ resumo, admin, onVoltar, onMudou }: { resumo: Resumo; admin: boolean; onVoltar: () => void; onMudou: () => Promise<void> }) {
  const { busy, msg, setMsg, run } = useAction();
  const [aj, setAj] = useState<Ajustes>(resumo.ajustes);
  const [fonteForm, setFonteForm] = useState<Fonte | "nova" | null>(null);
  const [previa, setPrevia] = useState<{ titulo: string; corpo: string }[] | null>(null);
  const [novaPalavra, setNovaPalavra] = useState("");
  const [palavraCat, setPalavraCat] = useState<string>("");
  const [novaCat, setNovaCat] = useState("");
  const [teste, setTeste] = useState<Record<number, Teste>>({});

  async function enviar<T>(fn: () => Promise<T>, ok?: string) {
    const r = await run(fn, ok);
    if (r !== undefined) await onMudou();
    return r;
  }

  const salvarAjustes = () => enviar(() => api("noticias/ajustes", { method: "PUT", body: JSON.stringify(aj) }), "Ajustes salvos.");
  async function verPrevia() {
    const r = await run(() => api<{ mensagens: { titulo: string; corpo: string }[] }>("noticias/previa"));
    if (r) setPrevia(r.mensagens);
  }
  async function testar(f: Fonte) {
    const r = await run(() => api<{ teste: Teste }>(`noticias/fontes/${f.id}/testar`, { method: "POST" }));
    if (r) { setTeste((t) => ({ ...t, [f.id]: r.teste })); await onMudou(); }
  }

  const desabilitado = !admin || busy;
  return (
    <div className="@container space-y-4">
      <ViewHeader
        title="Ajustes de Notícias"
        subtitle={admin ? "Fontes, categorias e avisos valem para todos os usuários." : "Só o administrador altera estes ajustes."}
        actions={<Button variant="outline" size="sm" onClick={onVoltar}>← Voltar às notícias</Button>}
      />
      <Notice msg={msg} onClose={() => setMsg(null)} />

      <Card title="Busca diária" actions={<Button size="sm" onClick={salvarAjustes} disabled={desabilitado}>Salvar</Button>}>
        <div className="grid gap-3 @lg:grid-cols-3">
          <Field label="Horário (São Paulo)"><input type="time" value={aj.hora} disabled={desabilitado} onChange={(e) => setAj({ ...aj, hora: e.target.value })} className={inputCls} /></Field>
          <Field label="Guardar por (dias)" hint="Favoritas nunca são apagadas."><input type="number" min={1} max={365} value={aj.retencaoDias} disabled={desabilitado}
            onChange={(e) => setAj({ ...aj, retencaoDias: Number(e.target.value) })} className={inputCls} /></Field>
          <div className="flex items-center gap-2 pt-5"><Toggle checked={aj.ativa} onChange={(v) => setAj({ ...aj, ativa: v })} disabled={desabilitado} label="Busca diária ligada" /><span className="text-sm">{aj.ativa ? "Ligada" : "Desligada"}</span></div>
        </div>
        <p className="mt-3 text-xs text-muted">Última busca: {resumo.ultimaBusca ? fmt(resumo.ultimaBusca, true) : "nenhuma ainda"} · {resumo.fontesOk} de {resumo.fontesAtivas} fontes ok.</p>
      </Card>

      <Card title="Categorias">
        <ul className="divide-y divide-line">
          {resumo.categorias.map((c) => <CategoriaLinha key={c.id} c={c} fontes={resumo.fontes.filter((f) => f.categoriaId === c.id).length} desabilitado={desabilitado} enviar={enviar} />)}
        </ul>
        {admin && (
          <form className="mt-3 flex gap-2" onSubmit={async (e) => { e.preventDefault(); if (await enviar(() => api("noticias/categorias", { method: "POST", body: JSON.stringify({ nome: novaCat }) }))) setNovaCat(""); }}>
            <input value={novaCat} onChange={(e) => setNovaCat(e.target.value)} maxLength={40} placeholder="Nova categoria (ex.: Cinema)" aria-label="Nova categoria" className={inputCls} />
            <Button type="submit" disabled={desabilitado || !novaCat.trim()}>Criar</Button>
          </form>
        )}
      </Card>

      <Card title="Avisos no WhatsApp" actions={<Button size="sm" variant="outline" onClick={verPrevia} disabled={!admin || busy}>Ver prévia</Button>}>
        <p className="mb-3 text-xs text-muted">
          Quando uma notícia nova bate com uma palavra (no título ou no resumo, sem diferenciar maiúsculas e acentos), o aviso sai pelo canal escolhido em
          Configurações › Notificações (evento “Notícias”). A mesma notícia nunca é avisada duas vezes; sem resultado, nada é enviado.
        </p>
        <ul className="divide-y divide-line">
          {resumo.palavras.length === 0 && <li className="py-2 text-sm text-faint">Nenhuma palavra-chave.</li>}
          {resumo.palavras.map((p) => (
            <li key={p.id} className="flex flex-wrap items-center gap-2 py-2">
              <span className="min-w-0 flex-1 truncate text-sm font-medium">{p.palavra}</span>
              <select aria-label={`Categoria de ${p.palavra}`} disabled={desabilitado} value={p.categoriaId ?? ""} className={`${inputCls} !w-auto !py-1 text-xs`}
                onChange={(e) => enviar(() => api(`noticias/palavras/${p.id}`, { method: "PUT", body: JSON.stringify(e.target.value ? { categoriaId: Number(e.target.value) } : { todasCategorias: true }) }))}>
                <option value="">Todas as categorias</option>
                {resumo.categorias.map((c) => <option key={c.id} value={c.id}>{c.nome}</option>)}
              </select>
              <Toggle checked={p.ativa} disabled={desabilitado} label={`Palavra ${p.palavra} ligada`} onChange={(v) => enviar(() => api(`noticias/palavras/${p.id}`, { method: "PUT", body: JSON.stringify({ ativa: v }) }))} />
              {admin && <Button size="sm" variant="danger" aria-label={`Apagar ${p.palavra}`} disabled={busy} onClick={() => enviar(() => api(`noticias/palavras/${p.id}`, { method: "DELETE" }))}><Icon name="trash" className="h-3.5 w-3.5" /></Button>}
            </li>
          ))}
        </ul>
        {admin && (
          <form className="mt-3 flex flex-wrap gap-2" onSubmit={async (e) => {
            e.preventDefault();
            const corpo = palavraCat ? { palavra: novaPalavra, categoriaId: Number(palavraCat) } : { palavra: novaPalavra, todasCategorias: true };
            if (await enviar(() => api("noticias/palavras", { method: "POST", body: JSON.stringify(corpo) }))) setNovaPalavra("");
          }}>
            <input value={novaPalavra} onChange={(e) => setNovaPalavra(e.target.value)} maxLength={60} placeholder="Palavra (ex.: CVE, java)" aria-label="Nova palavra-chave" className={`${inputCls} min-w-40 flex-1`} />
            <select aria-label="Categoria da nova palavra" value={palavraCat} onChange={(e) => setPalavraCat(e.target.value)} className={`${inputCls} !w-auto`}>
              <option value="">Todas as categorias</option>
              {resumo.categorias.map((c) => <option key={c.id} value={c.id}>{c.nome}</option>)}
            </select>
            <Button type="submit" disabled={desabilitado || !novaPalavra.trim()}>Adicionar</Button>
          </form>
        )}
        <fieldset className="mt-4 space-y-1.5" disabled={desabilitado}>
          <legend className="mb-1 text-xs font-medium text-muted">Modo da mensagem</legend>
          {([["busca", "Uma mensagem por busca (recomendado): junta tudo que bateu logo depois da busca"], ["noticia", "Uma mensagem por notícia"]] as const).map(([v, t]) => (
            <label key={v} className="flex items-start gap-2 text-sm">
              <input type="radio" name="modo" checked={aj.modoAviso === v} onChange={() => setAj({ ...aj, modoAviso: v })} className="mt-1" /> <span>{t}</span>
            </label>
          ))}
          <p className="text-[11px] text-faint">Clique em “Salvar” em Busca diária para gravar o modo.</p>
        </fieldset>
        {previa && (
          <div className="mt-3 rounded-lg border border-line bg-raised p-3" aria-label="Prévia da mensagem">
            <p className="mb-1 text-[11px] font-semibold uppercase tracking-wider text-faint">Prévia (nada foi enviado)</p>
            {previa.map((m, i) => <pre key={i} className="mb-2 whitespace-pre-wrap break-words font-sans text-sm last:mb-0"><strong>{m.titulo}</strong>{"\n"}{m.corpo}</pre>)}
          </div>
        )}
      </Card>

      <Card title="Fontes" actions={admin ? <Button size="sm" onClick={() => setFonteForm("nova")}><Icon name="plus" className="h-3.5 w-3.5" /> Adicionar fonte</Button> : null}>
        <div className="thin-scroll overflow-x-auto">
          <table className="w-full min-w-[720px] text-left text-sm">
            <thead className="text-xs text-faint">
              <tr><th className="pb-2 font-medium">Fonte</th><th className="pb-2 font-medium">Categoria</th><th className="pb-2 font-medium">Idioma</th><th className="pb-2 font-medium">Última busca</th><th className="pb-2 font-medium">Ativa</th><th className="pb-2" /></tr>
            </thead>
            <tbody className="divide-y divide-line align-top">
              {resumo.fontes.map((f) => (
                <tr key={f.id}>
                  <td className="py-2 pr-3">
                    <div className="font-medium">{f.nome}</div>
                    <div className="max-w-[260px] truncate text-xs text-faint" title={f.url}>{f.url}</div>
                  </td>
                  <td className="py-2 pr-3">
                    <select aria-label={`Categoria de ${f.nome}`} disabled={desabilitado} value={f.categoriaId} className={`${inputCls} !w-auto !py-1 text-xs`}
                      onChange={(e) => enviar(() => api(`noticias/fontes/${f.id}`, { method: "PUT", body: JSON.stringify({ categoriaId: Number(e.target.value) }) }))}>
                      {resumo.categorias.map((c) => <option key={c.id} value={c.id}>{c.nome}</option>)}
                    </select>
                  </td>
                  <td className="py-2 pr-3">
                    <select aria-label={`Idioma de ${f.nome}`} disabled={desabilitado} value={f.idioma} className={`${inputCls} !w-auto !py-1 text-xs`}
                      onChange={(e) => enviar(() => api(`noticias/fontes/${f.id}`, { method: "PUT", body: JSON.stringify({ idioma: e.target.value }) }))}>
                      <option value="PT">PT</option><option value="EN">EN</option>
                    </select>
                  </td>
                  <td className="py-2 pr-3 text-xs">
                    <span className="inline-flex items-center gap-1.5"><span aria-hidden="true" className="h-2 w-2 rounded-full" style={{ background: ESTADO_COR[f.estado] }} />{ESTADO_TXT[f.estado]}</span>
                    <div className="text-faint">{f.ultimaBusca ? `${fmt(f.ultimaBusca)} · ${f.itens} itens` : "—"}</div>
                    {f.mensagem && <div className="max-w-[240px] text-warn">{f.mensagem}</div>}
                    {teste[f.id] && <div className={teste[f.id].ok ? "text-accent" : "text-danger"}>{teste[f.id].ok ? `Teste: ${teste[f.id].itens} itens encontrados.` : `Teste: ${teste[f.id].mensagem}`}</div>}
                  </td>
                  <td className="py-2 pr-3"><Toggle checked={f.ativa} disabled={desabilitado} label={`Fonte ${f.nome} ativa`} onChange={(v) => enviar(() => api(`noticias/fontes/${f.id}`, { method: "PUT", body: JSON.stringify({ ativa: v }) }))} /></td>
                  <td className="py-2 text-right">
                    {admin && (
                      <span className="inline-flex gap-1">
                        <Button size="sm" variant="ghost" disabled={busy} onClick={() => testar(f)}>Testar</Button>
                        <Button size="sm" variant="ghost" aria-label={`Editar ${f.nome}`} disabled={busy} onClick={() => setFonteForm(f)}><Icon name="edit" className="h-3.5 w-3.5" /></Button>
                        <Button size="sm" variant="danger" aria-label={`Apagar ${f.nome}`} disabled={busy}
                          onClick={() => { if (window.confirm(`Apagar a fonte ${f.nome} e as notícias dela?`)) enviar(() => api(`noticias/fontes/${f.id}`, { method: "DELETE" })); }}><Icon name="trash" className="h-3.5 w-3.5" /></Button>
                      </span>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Card>

      {fonteForm && <FonteModal fonte={fonteForm === "nova" ? null : fonteForm} categorias={resumo.categorias} onClose={() => setFonteForm(null)} onSalva={async () => { await onMudou(); }} />}
    </div>
  );
}

function CategoriaLinha({ c, fontes, desabilitado, enviar }: { c: Categoria; fontes: number; desabilitado: boolean; enviar: <T>(fn: () => Promise<T>, ok?: string) => Promise<T | undefined> }) {
  const [nome, setNome] = useState(c.nome);
  useEffect(() => setNome(c.nome), [c.nome]);
  return (
    <li className="flex items-center gap-2 py-2">
      <input value={nome} disabled={desabilitado} maxLength={40} aria-label={`Nome da categoria ${c.nome}`} onChange={(e) => setNome(e.target.value)}
        onBlur={() => { if (nome.trim() && nome !== c.nome) enviar(() => api(`noticias/categorias/${c.id}`, { method: "PUT", body: JSON.stringify({ nome }) })); }}
        className={`${inputCls} !py-1`} />
      <span className="shrink-0 text-xs text-faint">{fontes} {fontes === 1 ? "fonte" : "fontes"}</span>
      <Button size="sm" variant="danger" aria-label={`Apagar categoria ${c.nome}`} disabled={desabilitado}
        title={fontes > 0 ? "Mova as fontes para outra categoria antes de apagar" : "Apagar categoria"}
        onClick={() => { if (window.confirm(`Apagar a categoria ${c.nome}?`)) enviar(() => api(`noticias/categorias/${c.id}`, { method: "DELETE" })); }}>
        <Icon name="trash" className="h-3.5 w-3.5" />
      </Button>
    </li>
  );
}

function FonteModal({ fonte, categorias, onClose, onSalva }: { fonte: Fonte | null; categorias: Categoria[]; onClose: () => void; onSalva: () => Promise<void> }) {
  const [nome, setNome] = useState(fonte?.nome ?? "");
  const [url, setUrl] = useState(fonte?.url ?? "");
  const [categoriaId, setCategoriaId] = useState<number>(fonte?.categoriaId ?? categorias[0]?.id ?? 0);
  const [idioma, setIdioma] = useState<"PT" | "EN">(fonte?.idioma ?? "EN");
  const { busy, msg, run } = useAction();
  const [resultado, setResultado] = useState<Teste | null>(null);

  async function salvar(e: React.FormEvent) {
    e.preventDefault();
    const corpo = JSON.stringify({ nome, url, categoriaId, idioma });
    const r = await run(() => (fonte
      ? api<{ teste?: Teste }>(`noticias/fontes/${fonte.id}`, { method: "PUT", body: corpo })
      : api<{ teste: Teste }>("noticias/fontes", { method: "POST", body: corpo })));
    if (!r) return;
    await onSalva();
    if (r.teste) setResultado(r.teste); else onClose();
  }

  return (
    <Modal title={fonte ? "Editar fonte" : "Adicionar fonte"} onClose={onClose}>
      {resultado ? (
        <div className="space-y-3">
          <Notice msg={resultado.ok
            ? { kind: "ok", text: `Fonte salva. Encontrei ${resultado.itens} itens${resultado.novas ? ` (${resultado.novas} novos)` : ""}.` }
            : { kind: "err", text: `Fonte salva, mas o teste falhou: ${resultado.mensagem ?? "erro desconhecido"}` }} />
          <div className="flex justify-end"><Button onClick={onClose}>Fechar</Button></div>
        </div>
      ) : (
        <form onSubmit={salvar} className="space-y-3">
          <Field label="Nome"><input value={nome} onChange={(e) => setNome(e.target.value)} maxLength={80} required className={inputCls} /></Field>
          <Field label="URL do feed (RSS ou Atom)" hint="Só http:// ou https://. Endereços internos são recusados. O feed é testado ao salvar.">
            <input value={url} onChange={(e) => setUrl(e.target.value)} maxLength={500} required inputMode="url" placeholder="https://exemplo.com/feed" className={inputCls} />
          </Field>
          <div className="grid gap-3 sm:grid-cols-2">
            <Field label="Categoria">
              <select value={categoriaId} onChange={(e) => setCategoriaId(Number(e.target.value))} className={inputCls}>
                {categorias.map((c) => <option key={c.id} value={c.id}>{c.nome}</option>)}
              </select>
            </Field>
            <Field label="Idioma (só um selo, sem tradução)">
              <select value={idioma} onChange={(e) => setIdioma(e.target.value as "PT" | "EN")} className={inputCls}><option value="PT">PT</option><option value="EN">EN</option></select>
            </Field>
          </div>
          <Notice msg={msg} />
          <div className="flex justify-end gap-2">
            <Button type="button" variant="ghost" onClick={onClose}>Cancelar</Button>
            <Button type="submit" disabled={busy || !nome.trim() || !url.trim()}>{busy ? "Testando o feed…" : "Salvar e testar"}</Button>
          </div>
        </form>
      )}
    </Modal>
  );
}
