"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { ApiError, api } from "@/lib/api";
import { Markdown } from "@/lib/markdown";
import { useShareContext } from "@/lib/workspace";
import { Badge, Button, Empty, Field, Modal, Notice, ViewHeader, inputCls, useAction } from "@/components/ui";
import { Icon } from "@/components/icons";
import { ReferenciasDaFala, SitesDeReferencia, selecaoDe, selecaoIncompleta, type Referencia, type SelecaoSite } from "@/components/sites-referencia";

/** Evolução do código pelo painel (REGRAS.md 18). Esta tela é core: o agente só a altera a pedido do admin. */

type Status = "TRABALHANDO" | "PRONTO" | "RESPONDIDO" | "FALHOU" | "APROVADO" | "REJEITADO";
type Pedido = {
  id: string; titulo: string; branch: string; status: Status; rodada: number; runUrl: string | null; modulo: string | null;
  prNumero: number | null; prUrl: string | null; testadoSha: string | null; mergeSha: string | null;
  criadoEm: string; atualizadoEm: string;
};
type Mensagem = { id: number; autor: "admin" | "agente" | "sistema"; texto: string; anexos: { nome: string; tamanho: number }[]; sites: Referencia[]; criadoEm: string };
type Anexo = { nome: string; conteudo: string };
type Estado = { configurado: boolean; hml: boolean; pedidos: Pedido[]; maisFeitos: boolean; docPasta: string | null; modulos: string[] };
type Detalhe = { pedido: Pedido; mensagens: Mensagem[] };

const STATUS: Record<Status, { label: string; tone: "neutral" | "accent" | "warn" | "danger" | "ok" }> = {
  TRABALHANDO: { label: "Agente trabalhando", tone: "warn" },
  PRONTO: { label: "Pronto para testar", tone: "accent" },
  RESPONDIDO: { label: "Respondeu", tone: "neutral" },
  FALHOU: { label: "Falhou", tone: "danger" },
  APROVADO: { label: "Aprovado", tone: "ok" },
  REJEITADO: { label: "Rejeitado", tone: "neutral" },
};

const quando = (iso: string) =>
  new Date(iso).toLocaleString("pt-BR", { day: "2-digit", month: "2-digit", hour: "2-digit", minute: "2-digit" });

type Rascunho = { titulo: string; texto: string; modulo?: string; sites?: SelecaoSite[] };

/** Os sites da última fala do admin: a próxima já vem com eles marcados. */
const sitesDaUltimaFala = (d: Detalhe) => selecaoDe([...d.mensagens].reverse().find((m) => m.autor === "admin")?.sites);

/** Modelo de pedido novo: com a documentação do agente ativa, a Entrega já pede o README do módulo (REGRAS.md 15.3). */
const caminhoReadme = (pasta: string, modulo: string) => `${pasta}/projects/${modulo || "<módulo>"}/`;
const modeloDePedido = (pasta: string | null, modulo: string) =>
  pasta ? `O que mudar:\n\n\nEntrega:\n- Atualizar o README do módulo em \`${caminhoReadme(pasta, modulo)}\`\n` : "";

/** Mesmos limites do backend (EvolucaoTexto): até 10 arquivos .txt/.md e 50 mil caracteres somando texto e arquivos. */
const MAX_ANEXOS = 10;
const MAX_TOTAL = 50_000;
const numero = (n: number) => n.toLocaleString("pt-BR");
const tamanhoDosAnexos = (a: Anexo[]) => a.reduce((n, x) => n + x.conteudo.length, 0);

/** Lê os arquivos escolhidos no próprio navegador (nada é enviado até o pedido ser criado). Devolve os aceitos e o aviso. */
async function lerArquivos(files: FileList | null, atuais: Anexo[], tamanhoTexto: number): Promise<{ lista: Anexo[]; aviso: string | null }> {
  const lista = [...atuais];
  let aviso: string | null = null;
  for (const f of Array.from(files ?? [])) {
    if (!/\.(txt|md)$/i.test(f.name)) { aviso = `${f.name}: só arquivos .txt ou .md.`; continue; }
    if (lista.length >= MAX_ANEXOS) { aviso = `No máximo ${MAX_ANEXOS} arquivos.`; break; }
    if (f.size > MAX_TOTAL * 4) { aviso = `${f.name}: grande demais.`; continue; }
    const conteudo = (await f.text()).replace(/\r\n?/g, "\n").replace(/^\uFEFF/, "");
    // eslint-disable-next-line no-control-regex
    if (!conteudo.trim() || /[\u0000-\u0008\u000B\u000C\u000E-\u001F]/.test(conteudo)) { aviso = `${f.name}: vazio ou não é texto.`; continue; }
    if (tamanhoTexto + tamanhoDosAnexos(lista) + conteudo.length > MAX_TOTAL) {
      aviso = `${f.name}: passaria de ${numero(MAX_TOTAL)} caracteres no total (texto + arquivos).`;
      continue;
    }
    lista.push({ nome: f.name, conteudo });
  }
  return { lista, aviso };
}

/** Botão "Anexar .txt" e a lista dos arquivos escolhidos, com o total de caracteres. */
function Anexos({ anexos, tamanhoTexto, onChange, onAviso, disabled }: {
  anexos: Anexo[]; tamanhoTexto: number; onChange: (a: Anexo[]) => void; onAviso: (t: string | null) => void; disabled?: boolean;
}) {
  const entrada = useRef<HTMLInputElement>(null);
  async function escolher(files: FileList | null) {
    const r = await lerArquivos(files, anexos, tamanhoTexto);
    onChange(r.lista);
    onAviso(r.aviso);
    if (entrada.current) entrada.current.value = "";
  }
  return (
    <div className="mt-2">
      <input ref={entrada} type="file" accept=".txt,.md,text/plain,text/markdown" multiple className="hidden"
        onChange={(e) => { void escolher(e.target.files); }} />
      <div className="flex flex-wrap items-center gap-2">
        <Button type="button" variant="outline" size="sm" disabled={disabled || anexos.length >= MAX_ANEXOS} onClick={() => entrada.current?.click()}>
          Anexar arquivo .txt
        </Button>
        {anexos.map((a, i) => (
          <span key={`${a.nome}-${i}`} className="inline-flex items-center gap-1 rounded-lg border border-line bg-raised px-2 py-1 text-xs">
            <span className="max-w-[12rem] truncate">{a.nome}</span>
            <span className="text-muted">({numero(a.conteudo.length)})</span>
            <button type="button" aria-label={`Remover ${a.nome}`} className="text-muted hover:text-danger" disabled={disabled}
              onClick={() => { onChange(anexos.filter((_, j) => j !== i)); onAviso(null); }}>×</button>
          </span>
        ))}
      </div>
      {anexos.length > 0 && (
        <p className="mt-1 text-xs text-muted">Texto + arquivos: {numero(tamanhoTexto + tamanhoDosAnexos(anexos))} / {numero(MAX_TOTAL)} caracteres</p>
      )}
    </div>
  );
}

const corta = (s: string, max: number) => (s.length > max ? `${s.slice(0, max)}…` : s);

function resumoDoPedido(p: Pedido): string {
  return [STATUS[p.status].label, p.prNumero ? `PR #${p.prNumero}` : null, p.mergeSha ? `merge ${p.mergeSha.slice(0, 7)}` : null]
    .filter(Boolean).join(", ");
}

/** A conversa do pedido como contexto do Chat (até ~6 mil caracteres): as falas mais recentes têm prioridade. */
function contextoDoPedido(d: Detalhe): string {
  const p = d.pedido;
  const head = `Pedido de evolução de código "${p.titulo}" (${resumoDoPedido(p)}; rodada ${p.rodada}; branch ${p.branch}).\nConversa, da mais antiga para a mais recente:\n\n`;
  const max = 5_900 - head.length;
  const out: string[] = [];
  let total = 0;
  for (let i = d.mensagens.length - 1; i >= 0; i--) {
    const f = `[${d.mensagens[i].autor}] ${d.mensagens[i].texto.trim()}`;
    if (total + f.length + 2 > max) {
      out.unshift(out.length ? "[falas mais antigas omitidas]" : corta(f, max));
      break;
    }
    out.unshift(f);
    total += f.length + 2;
  }
  return head + out.join("\n\n");
}

/** Pedido novo a partir de um encerrado: o que foi pedido e o que o agente entregou. O antigo não muda. */
function rascunhoContinuacao(d: Detalhe): Rascunho {
  const p = d.pedido;
  const pedido = d.mensagens.find((m) => m.autor === "admin")?.texto.trim() ?? "";
  const entrega = [...d.mensagens].reverse().find((m) => m.autor === "agente")?.texto.trim() ?? "(sem resposta do agente)";
  return {
    titulo: corta(`Continuação: ${p.titulo}`, 117),
    texto:
      `Continuação do pedido "${p.titulo}" (${resumoDoPedido(p)}).\n\n` +
      `O que foi pedido:\n${corta(pedido, 3_000)}\n\n` +
      `O que o agente entregou (última resposta):\n${corta(entrega, 4_000)}\n\n` +
      "O que quero agora:\n",
    sites: sitesDaUltimaFala(d),
  };
}

export function EvolucoesView() {
  const [estado, setEstado] = useState<Estado | null>(null);
  const [atual, setAtual] = useState<Detalhe | null>(null);
  /** Pedido novo: em branco, ou já com o resumo de um pedido encerrado ("a partir deste"). */
  const [novo, setNovo] = useState<Rascunho | null>(null);
  const [texto, setTexto] = useState("");
  const [anexos, setAnexos] = useState<Anexo[]>([]);
  const [sites, setSites] = useState<SelecaoSite[]>([]);
  const { busy, msg, setMsg, run } = useAction();
  const fim = useRef<HTMLDivElement>(null);
  /** Só no celular: uma coisa por vez, a lista de pedidos ou a conversa do pedido (no desktop aparecem juntas). */
  const [tela, setTela] = useState<"lista" | "conversa">("lista");

  /** Pedidos feitos (aprovados/rejeitados) mostrados: 10, e "Ver mais 10" a cada clique. Os abertos vêm sempre. */
  const [feitos, setFeitos] = useState(10);
  const carregar = useCallback(async () => setEstado(await api<Estado>(`evolucao?feitos=${feitos}`)), [feitos]);
  const abrir = useCallback(async (id: string) => setAtual(await api<Detalhe>(`evolucao/${id}`)), []);
  const escolher = async (id: string) => { await run(() => abrir(id)); setTela("conversa"); };

  useEffect(() => { carregar().catch((e: Error) => setMsg({ kind: "err", text: e.message })); }, [carregar, setMsg]);

  // Abre o pedido aberto (ou o mais recente) na primeira carga
  useEffect(() => {
    if (!estado || atual) return;
    const alvo = estado.pedidos.find((p) => p.status !== "APROVADO" && p.status !== "REJEITADO") ?? estado.pedidos[0];
    if (alvo) abrir(alvo.id).catch(() => {});
  }, [estado, atual, abrir]);

  // Enquanto o agente trabalha, consulta a cada 10 s
  const trabalhando = atual?.pedido.status === "TRABALHANDO";
  useEffect(() => {
    if (!trabalhando || !atual) return;
    const id = atual.pedido.id;
    const t = setInterval(() => {
      api<Detalhe>(`evolucao/${id}`).then((d) => {
        setAtual(d);
        if (d.pedido.status !== "TRABALHANDO") carregar().catch(() => {});
      }).catch(() => {});
    }, 10_000);
    return () => clearInterval(t);
  }, [trabalhando, atual, carregar]);

  // Ao trocar de pedido ou enviar uma fala, o seletor volta aos sites da última fala do admin
  const ultimaDoAdmin = atual ? [...atual.mensagens].reverse().find((m) => m.autor === "admin") : undefined;
  const chaveDosSites = JSON.stringify(selecaoDe(ultimaDoAdmin?.sites));
  useEffect(() => { setSites(JSON.parse(chaveDosSites) as SelecaoSite[]); }, [atual?.pedido.id, ultimaDoAdmin?.id, chaveDosSites]);

  useEffect(() => { fim.current?.scrollIntoView({ block: "end" }); }, [atual?.mensagens.length]);

  // Com um pedido na tela, o Chat ao lado recebe a conversa dele (dá para perguntar "por que decidimos assim?")
  useShareContext(atual ? `Evolução: ${atual.pedido.titulo}` : "Evoluções", atual ? contextoDoPedido(atual) : "");

  async function acao(caminho: "aprovar" | "rejeitar" | "voltar", pergunta: string, ok: string) {
    if (!atual || !confirm(pergunta)) return;
    const d = await run(() => api<Detalhe>(`evolucao/${atual.pedido.id}/${caminho}`, { method: "POST" }), ok);
    if (d) { setAtual(d); await carregar(); }
  }

  /** PR que toca o core: o backend responde 428 com a lista; o admin confirma e aprova de novo (REGRAS.md 18.3). */
  async function aprovar() {
    if (!atual || !confirm("Aprovar? O PR vai para a main e o deploy em produção começa.")) return;
    const url = `evolucao/${atual.pedido.id}/aprovar`;
    let cancelado = false;
    const d = await run(async () => {
      try {
        return await api<Detalhe>(url, { method: "POST" });
      } catch (e) {
        if (!(e instanceof ApiError) || e.status !== 428) throw e;
        if (!confirm(`${e.message}\n\nAprovar mesmo assim?`)) { cancelado = true; return undefined; }
        return await api<Detalhe>(url, { method: "POST", body: JSON.stringify({ confirmarCore: true }) });
      }
    });
    if (cancelado) { setMsg({ kind: "ok", text: "Aprovação cancelada. Nada mudou." }); return; }
    if (d) { setAtual(d); setMsg({ kind: "ok", text: "Aprovado. Deploy em andamento." }); await carregar(); }
  }

  async function enviar() {
    if (!atual || !texto.trim() || selecaoIncompleta(sites)) return;
    const d = await run(() => api<Detalhe>(`evolucao/${atual.pedido.id}/mensagens`, { method: "POST", body: JSON.stringify({ texto, anexos, sites }) }));
    if (d) { setAtual(d); setTexto(""); setAnexos([]); await carregar(); }
  }

  async function entrarHml() {
    // Abre a aba antes da chamada: navegador não bloqueia como pop-up
    const aba = window.open("about:blank", "_blank");
    const r = await run(() => api<{ url: string }>("evolucao/hml/entrar", { method: "POST" }));
    if (r && aba) aba.location.href = r.url;
    else aba?.close();
  }

  const p = atual?.pedido;
  const aberto = p && p.status !== "APROVADO" && p.status !== "REJEITADO";
  /** Só o aprovado mais recente pode voltar versão (a lista vem do mais novo para o mais antigo). */
  const ultimoAprovadoId = estado?.pedidos.find((x) => x.status === "APROVADO")?.id ?? null;
  const temAberto = estado?.pedidos.some((x) => x.status !== "APROVADO" && x.status !== "REJEITADO") ?? false;

  return (
    <div className="flex h-full min-h-0 flex-col">
      <div className={tela === "conversa" ? "hidden md:block" : ""}>
      <ViewHeader
        title="Evoluções"
        subtitle="Peça mudanças no código do Geomis. O agente trabalha numa branch, você testa na homologação e aprova."
        actions={
          <Button className="w-full md:w-auto" onClick={() => setNovo({ titulo: "", texto: modeloDePedido(estado?.docPasta ?? null, "") })} disabled={!estado?.configurado || temAberto}
            title={temAberto ? "Aprove ou rejeite o pedido aberto antes" : undefined}>
            <Icon name="plus" /> Novo pedido
          </Button>
        }
      />
      </div>
      <Notice msg={msg} onClose={() => setMsg(null)} />

      {estado && !estado.configurado && (
        <div className="mb-4 rounded-xl border border-line bg-panel p-4 text-sm text-muted">
          Ainda não configurado. Falta o <code>EVOLUCAO_GITHUB_TOKEN</code> (token só deste repositório) no backend e o
          segredo <code>CLAUDE_CODE_OAUTH_TOKEN</code> no GitHub. Veja REGRAS.md, seção 18.6.
        </div>
      )}

      <div className="flex min-h-0 flex-1 flex-col gap-4 md:flex-row">
        <aside className={`thin-scroll min-h-0 flex-1 overflow-y-auto md:block md:w-64 md:flex-none md:shrink-0 ${tela === "lista" ? "block" : "hidden"}`}>
          {!estado ? <p className="text-sm text-muted">Carregando…</p>
            : estado.pedidos.length === 0 ? <Empty>Nenhum pedido ainda.</Empty>
            : (
              <ul className="space-y-1">
                {estado.pedidos.map((x) => (
                  <li key={x.id}>
                    <button onClick={() => escolher(x.id)}
                      className={`w-full rounded-lg border px-3 py-2 text-left text-sm transition ${p?.id === x.id ? "border-accent bg-accent-soft" : "border-line hover:border-accent"}`}>
                      <span className="block truncate font-medium">{x.titulo}</span>
                      <span className="mt-1 flex items-center justify-between gap-2">
                        <Badge tone={STATUS[x.status].tone}>{STATUS[x.status].label}</Badge>
                        <span className="text-[11px] text-muted">{quando(x.criadoEm)}</span>
                      </span>
                    </button>
                  </li>
                ))}
              </ul>
            )}
          {estado?.maisFeitos && (
            <Button variant="outline" size="sm" className="mt-2 w-full" onClick={() => setFeitos((n) => n + 10)}>
              Ver mais 10 feitos
            </Button>
          )}
        </aside>

        <section className={`min-h-0 min-w-0 flex-1 flex-col rounded-xl border border-line bg-panel md:flex ${tela === "conversa" ? "flex" : "hidden"}`}>
          {!p ? <div className="p-6"><Empty>Escolha um pedido ou crie um novo.</Empty></div> : (
            <>
              <header className="flex flex-wrap items-center justify-between gap-2 border-b border-line px-3 py-3 md:px-4">
                <div className="flex min-w-0 items-start gap-2">
                  <button onClick={() => setTela("lista")} aria-label="Voltar para os pedidos"
                    className="-ml-1 shrink-0 rounded-lg px-2 py-1 text-sm text-accent hover:bg-raised md:hidden">← Pedidos</button>
                </div>
                <div className="min-w-0 basis-full md:basis-auto">
                  <h2 className="truncate font-semibold">{p.titulo}</h2>
                  <p className="mt-0.5 flex flex-wrap items-center gap-2 text-xs text-muted">
                    <Badge tone={STATUS[p.status].tone}>{STATUS[p.status].label}</Badge>
                    <span>rodada {p.rodada}</span>
                    {p.modulo && <span>módulo {p.modulo}</span>}
                    <code className="truncate">{p.branch}</code>
                    {p.prUrl && <a className="text-accent hover:underline" href={p.prUrl} target="_blank" rel="noreferrer">PR #{p.prNumero}</a>}
                    {p.runUrl && <a className="text-accent hover:underline" href={p.runUrl} target="_blank" rel="noreferrer">execução</a>}
                  </p>
                </div>
                <div className="grid w-full grid-cols-2 gap-2 md:flex md:w-auto md:flex-wrap">
                  {p.status === "PRONTO" && estado?.hml && (
                    <Button variant="outline" size="sm" className="col-span-2 md:col-span-1" disabled={busy} onClick={entrarHml}><Icon name="external" /> Entrar na homologação</Button>
                  )}
                  {p.status === "PRONTO" && (
                    <Button size="sm" disabled={busy}
                      onClick={aprovar}>
                      Aprovar
                    </Button>
                  )}
                  {aberto && (
                    <Button variant="danger" size="sm" disabled={busy}
                      onClick={() => acao("rejeitar", "Rejeitar? O PR é fechado e nada vai para a produção.", "Rejeitado.")}>
                      Rejeitar
                    </Button>
                  )}
                  {!aberto && !temAberto && estado?.configurado && (
                    <Button variant="outline" size="sm" className="col-span-2 md:col-span-1" disabled={busy} onClick={() => atual && setNovo(rascunhoContinuacao(atual))}
                      title="Abre um pedido novo já com o resumo deste">
                      <Icon name="plus" /> Novo pedido a partir deste
                    </Button>
                  )}
                  {p.status === "APROVADO" && p.id === ultimoAprovadoId && (
                    <Button variant="danger" size="sm" disabled={busy}
                      onClick={() => acao("voltar", "Voltar a produção para a versão anterior e reverter este merge na main?", "Voltando a versão.")}>
                      Voltar versão
                    </Button>
                  )}
                </div>
              </header>

              <div className="thin-scroll min-h-0 flex-1 space-y-3 overflow-y-auto p-3 md:p-4">
                {atual.mensagens.map((m) => (
                  <div key={m.id} className={m.autor === "admin" ? "flex justify-end" : ""}>
                    {m.autor === "sistema" ? (
                      <p className="whitespace-pre-wrap rounded-lg bg-raised px-3 py-2 text-xs text-muted">{m.texto}</p>
                    ) : (
                      <div className={`max-w-[92%] break-words rounded-xl md:max-w-[85%] px-3 py-2 text-sm ${m.autor === "admin" ? "bg-accent text-accent-ink" : "border border-line"}`}>
                        {m.autor === "agente" ? <div className="md"><Markdown source={m.texto} /></div> : <p className="whitespace-pre-wrap">{m.texto}</p>}
                        {m.anexos?.length > 0 && (
                          <ul className="mt-1 space-y-0.5 text-xs opacity-90">
                            {m.anexos.map((a, i) => <li key={`${a.nome}-${i}`}>📎 {a.nome} ({numero(a.tamanho)} caracteres)</li>)}
                          </ul>
                        )}
                        {m.sites?.length > 0 && <ReferenciasDaFala referencias={m.sites} />}
                        <span className="mt-1 block text-right text-[10px] opacity-70">{quando(m.criadoEm)}</span>
                      </div>
                    )}
                  </div>
                ))}
                {trabalhando && <p className="text-xs text-muted">O agente está trabalhando (costuma levar de 5 a 20 minutos)…</p>}
                <div ref={fim} />
              </div>

              {aberto && (
                <footer className="border-t border-line p-3">
                  <textarea className={`${inputCls} min-h-[64px]`} value={texto} maxLength={20_000}
                    disabled={busy || trabalhando}
                    placeholder={trabalhando ? "Aguarde o agente terminar esta rodada." : "Peça um ajuste ou responda ao agente…"}
                    onChange={(e) => setTexto(e.target.value)}
                    onKeyDown={(e) => { if (e.key === "Enter" && (e.ctrlKey || e.metaKey)) enviar(); }} />
                  <Anexos anexos={anexos} tamanhoTexto={texto.length} onChange={setAnexos} disabled={busy || trabalhando}
                    onAviso={(t) => setMsg(t ? { kind: "err", text: t } : null)} />
                  <SitesDeReferencia key={p.id} selecao={sites} onChange={setSites} disabled={busy || trabalhando} />
                  <div className="mt-2 flex justify-end">
                    <Button size="sm" disabled={busy || trabalhando || !texto.trim() || selecaoIncompleta(sites)} onClick={enviar}><Icon name="send" /> Enviar</Button>
                  </div>
                </footer>
              )}
            </>
          )}
        </section>
      </div>

      {novo && (
        <NovoPedido
          inicial={novo}
          docPasta={estado?.docPasta ?? null}
          modulos={estado?.modulos ?? []}
          onClose={() => setNovo(null)}
          onCriado={async (d) => { setNovo(null); setAtual(d); setTela("conversa"); await carregar(); }}
        />
      )}
    </div>
  );
}

function NovoPedido({ inicial, docPasta, modulos, onClose, onCriado }: {
  inicial: Rascunho; docPasta: string | null; modulos: string[]; onClose: () => void; onCriado: (d: Detalhe) => void;
}) {
  const [titulo, setTitulo] = useState(inicial.titulo);
  const [texto, setTexto] = useState(inicial.texto);
  const [modulo, setModulo] = useState(inicial.modulo ?? "");
  const [anexos, setAnexos] = useState<Anexo[]>([]);
  const [sites, setSites] = useState<SelecaoSite[]>(inicial.sites ?? []);
  const { busy, msg, setMsg, run } = useAction();

  /** Trocar o módulo acompanha o caminho do README na linha da Entrega, se ela ainda estiver no texto. */
  function escolherModulo(novo: string) {
    if (docPasta) setTexto((t) => t.split(caminhoReadme(docPasta, modulo)).join(caminhoReadme(docPasta, novo)));
    setModulo(novo);
  }

  async function criar() {
    const d = await run(() => api<Detalhe>("evolucao", { method: "POST", body: JSON.stringify({ titulo, texto, modulo: modulo || null, anexos, sites }) }));
    if (d) onCriado(d);
  }

  return (
    <Modal title="Novo pedido de código" onClose={onClose} wide>
      <div className="space-y-3">
        <Field label="Título" hint="Vira o nome da branch e do PR.">
          <input className={inputCls} value={titulo} maxLength={120} onChange={(e) => setTitulo(e.target.value)}
            placeholder="Ex.: Coluna Revisão no kanban" autoFocus />
        </Field>
        {docPasta && (
          <Field label="Módulo (opcional)" hint="Ao aprovar, o Geomis atualiza o README deste módulo na documentação do agente. Sem módulo, vira uma tarefa no board.">
            <select className={inputCls} value={modulo} onChange={(e) => escolherModulo(e.target.value)}>
              <option value="">Nenhum</option>
              {modulos.map((m) => <option key={m} value={m}>{m}</option>)}
            </select>
          </Field>
        )}
        <Field label="O que mudar" hint="Descreva como você quer (até 20 mil caracteres no campo). Para algo maior, anexe arquivos .txt ou .md de referência: texto + arquivos somam até 50 mil caracteres. Arraste o canto para aumentar o campo.">
          <textarea className={`${inputCls} min-h-[40dvh] resize-y`} value={texto} maxLength={20_000} onChange={(e) => setTexto(e.target.value)}
            placeholder="Ex.: Quero uma coluna Revisão entre Fazendo e Feito, com a mesma cor de Bloqueado…" />
          <p className="mt-1 text-right text-xs text-muted">{texto.length.toLocaleString("pt-BR")} / 20.000 caracteres</p>
          <Anexos anexos={anexos} tamanhoTexto={texto.length} onChange={setAnexos} disabled={busy}
            onAviso={(t) => setMsg(t ? { kind: "err", text: t } : null)} />
        </Field>
        <div>
          <span className="block text-xs font-medium text-muted">Sites de referência (opcional)</span>
          <SitesDeReferencia selecao={sites} onChange={setSites} disabled={busy} />
          <span className="mt-1 block text-[11px] text-faint">
            O agente lê os arquivos só para consulta, com segredos ocultados; até 8 MB por rodada. Eles passam por uma branch
            temporária do repositório no GitHub, apagada quando a rodada termina.
          </span>
        </div>
        <p className="text-xs text-muted">
          O agente pode mexer em qualquer parte, inclusive no core (login, permissões, pipeline, dependências): se mexer,
          a aprovação lista esses arquivos e pede sua confirmação. O teste é na homologação, com banco vazio; nada vai para
          a produção sem a sua aprovação.
        </p>
        <Notice msg={msg} onClose={() => setMsg(null)} />
        <div className="flex justify-end gap-2">
          <Button variant="ghost" onClick={onClose}>Cancelar</Button>
          <Button disabled={busy || titulo.trim().length < 3 || !texto.trim() || selecaoIncompleta(sites)} onClick={criar}>Pedir ao agente</Button>
        </div>
      </div>
    </Modal>
  );
}
