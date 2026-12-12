"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { api } from "@/lib/api";
import { Markdown } from "@/lib/markdown";
import { useShareContext } from "@/lib/workspace";
import { Badge, Button, Empty, Field, Modal, Notice, ViewHeader, inputCls, useAction } from "@/components/ui";
import { Icon } from "@/components/icons";

/** Evolução do código pelo painel (REGRAS.md 18). Esta tela é core: o agente de código não a altera. */

type Status = "TRABALHANDO" | "PRONTO" | "RESPONDIDO" | "FALHOU" | "APROVADO" | "REJEITADO";
type Pedido = {
  id: string; titulo: string; branch: string; status: Status; rodada: number; runUrl: string | null;
  prNumero: number | null; prUrl: string | null; testadoSha: string | null; mergeSha: string | null;
  criadoEm: string; atualizadoEm: string;
};
type Mensagem = { id: number; autor: "admin" | "agente" | "sistema"; texto: string; criadoEm: string };
type Estado = { configurado: boolean; hml: boolean; pedidos: Pedido[] };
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

export function EvolucoesView() {
  const [estado, setEstado] = useState<Estado | null>(null);
  const [atual, setAtual] = useState<Detalhe | null>(null);
  const [novo, setNovo] = useState(false);
  const [texto, setTexto] = useState("");
  const { busy, msg, setMsg, run } = useAction();
  const fim = useRef<HTMLDivElement>(null);

  const carregar = useCallback(async () => setEstado(await api<Estado>("evolucao")), []);
  const abrir = useCallback(async (id: string) => setAtual(await api<Detalhe>(`evolucao/${id}`)), []);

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

  useEffect(() => { fim.current?.scrollIntoView({ block: "end" }); }, [atual?.mensagens.length]);

  useShareContext("Evoluções", atual ? `Pedido de código "${atual.pedido.titulo}" — ${STATUS[atual.pedido.status].label}` : "");

  async function acao(caminho: "aprovar" | "rejeitar" | "voltar", pergunta: string, ok: string) {
    if (!atual || !confirm(pergunta)) return;
    const d = await run(() => api<Detalhe>(`evolucao/${atual.pedido.id}/${caminho}`, { method: "POST" }), ok);
    if (d) { setAtual(d); await carregar(); }
  }

  async function enviar() {
    if (!atual || !texto.trim()) return;
    const d = await run(() => api<Detalhe>(`evolucao/${atual.pedido.id}/mensagens`, { method: "POST", body: JSON.stringify({ texto }) }));
    if (d) { setAtual(d); setTexto(""); await carregar(); }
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
  const temAberto = estado?.pedidos.some((x) => x.status !== "APROVADO" && x.status !== "REJEITADO") ?? false;

  return (
    <div className="flex h-full min-h-0 flex-col">
      <ViewHeader
        title="Evoluções"
        subtitle="Peça mudanças no código do Geomis. O agente trabalha numa branch, você testa na homologação e aprova."
        actions={
          <Button onClick={() => setNovo(true)} disabled={!estado?.configurado || temAberto}
            title={temAberto ? "Aprove ou rejeite o pedido aberto antes" : undefined}>
            <Icon name="plus" /> Novo pedido
          </Button>
        }
      />
      <Notice msg={msg} onClose={() => setMsg(null)} />

      {estado && !estado.configurado && (
        <div className="mb-4 rounded-xl border border-line bg-panel p-4 text-sm text-muted">
          Ainda não configurado. Falta o <code>EVOLUCAO_GITHUB_TOKEN</code> (token só deste repositório) no backend e o
          segredo <code>CLAUDE_CODE_OAUTH_TOKEN</code> no GitHub. Veja REGRAS.md, seção 18.6.
        </div>
      )}

      <div className="flex min-h-0 flex-1 flex-col gap-4 md:flex-row">
        <aside className="thin-scroll shrink-0 overflow-y-auto md:w-64">
          {!estado ? <p className="text-sm text-muted">Carregando…</p>
            : estado.pedidos.length === 0 ? <Empty>Nenhum pedido ainda.</Empty>
            : (
              <ul className="space-y-1">
                {estado.pedidos.map((x) => (
                  <li key={x.id}>
                    <button onClick={() => run(() => abrir(x.id))}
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
        </aside>

        <section className="flex min-h-0 min-w-0 flex-1 flex-col rounded-xl border border-line bg-panel">
          {!p ? <div className="p-6"><Empty>Escolha um pedido ou crie um novo.</Empty></div> : (
            <>
              <header className="flex flex-wrap items-center justify-between gap-2 border-b border-line px-4 py-3">
                <div className="min-w-0">
                  <h2 className="truncate font-semibold">{p.titulo}</h2>
                  <p className="mt-0.5 flex flex-wrap items-center gap-2 text-xs text-muted">
                    <Badge tone={STATUS[p.status].tone}>{STATUS[p.status].label}</Badge>
                    <span>rodada {p.rodada}</span>
                    <code className="truncate">{p.branch}</code>
                    {p.prUrl && <a className="text-accent hover:underline" href={p.prUrl} target="_blank" rel="noreferrer">PR #{p.prNumero}</a>}
                    {p.runUrl && <a className="text-accent hover:underline" href={p.runUrl} target="_blank" rel="noreferrer">execução</a>}
                  </p>
                </div>
                <div className="flex flex-wrap gap-2">
                  {p.status === "PRONTO" && estado?.hml && (
                    <Button variant="outline" size="sm" disabled={busy} onClick={entrarHml}><Icon name="external" /> Entrar na homologação</Button>
                  )}
                  {p.status === "PRONTO" && (
                    <Button size="sm" disabled={busy}
                      onClick={() => acao("aprovar", "Aprovar? O PR vai para a main e o deploy em produção começa.", "Aprovado. Deploy em andamento.")}>
                      Aprovar
                    </Button>
                  )}
                  {aberto && (
                    <Button variant="danger" size="sm" disabled={busy}
                      onClick={() => acao("rejeitar", "Rejeitar? O PR é fechado e nada vai para a produção.", "Rejeitado.")}>
                      Rejeitar
                    </Button>
                  )}
                  {p.status === "APROVADO" && (
                    <Button variant="danger" size="sm" disabled={busy}
                      onClick={() => acao("voltar", "Voltar a produção para a versão anterior e reverter este merge na main?", "Voltando a versão.")}>
                      Voltar versão
                    </Button>
                  )}
                </div>
              </header>

              <div className="thin-scroll min-h-0 flex-1 space-y-3 overflow-y-auto p-4">
                {atual.mensagens.map((m) => (
                  <div key={m.id} className={m.autor === "admin" ? "flex justify-end" : ""}>
                    {m.autor === "sistema" ? (
                      <p className="whitespace-pre-wrap rounded-lg bg-raised px-3 py-2 text-xs text-muted">{m.texto}</p>
                    ) : (
                      <div className={`max-w-[85%] rounded-xl px-3 py-2 text-sm ${m.autor === "admin" ? "bg-accent text-accent-ink" : "border border-line"}`}>
                        {m.autor === "agente" ? <div className="md"><Markdown source={m.texto} /></div> : <p className="whitespace-pre-wrap">{m.texto}</p>}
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
                  <textarea className={`${inputCls} min-h-[72px]`} value={texto} maxLength={20_000}
                    disabled={busy || trabalhando}
                    placeholder={trabalhando ? "Aguarde o agente terminar esta rodada." : "Peça um ajuste ou responda ao agente…"}
                    onChange={(e) => setTexto(e.target.value)}
                    onKeyDown={(e) => { if (e.key === "Enter" && (e.ctrlKey || e.metaKey)) enviar(); }} />
                  <div className="mt-2 flex justify-end">
                    <Button size="sm" disabled={busy || trabalhando || !texto.trim()} onClick={enviar}><Icon name="send" /> Enviar</Button>
                  </div>
                </footer>
              )}
            </>
          )}
        </section>
      </div>

      {novo && (
        <NovoPedido
          onClose={() => setNovo(false)}
          onCriado={async (d) => { setNovo(false); setAtual(d); await carregar(); }}
        />
      )}
    </div>
  );
}

function NovoPedido({ onClose, onCriado }: { onClose: () => void; onCriado: (d: Detalhe) => void }) {
  const [titulo, setTitulo] = useState("");
  const [texto, setTexto] = useState("");
  const { busy, msg, setMsg, run } = useAction();

  async function criar() {
    const d = await run(() => api<Detalhe>("evolucao", { method: "POST", body: JSON.stringify({ titulo, texto }) }));
    if (d) onCriado(d);
  }

  return (
    <Modal title="Novo pedido de código" onClose={onClose} wide>
      <div className="space-y-3">
        <Field label="Título" hint="Vira o nome da branch e do PR.">
          <input className={inputCls} value={titulo} maxLength={120} onChange={(e) => setTitulo(e.target.value)}
            placeholder="Ex.: Coluna Revisão no kanban" autoFocus />
        </Field>
        <Field label="O que mudar" hint="Descreva como você quer. O agente pergunta se ficar ambíguo.">
          <textarea className={`${inputCls} min-h-[160px]`} value={texto} maxLength={20_000} onChange={(e) => setTexto(e.target.value)}
            placeholder="Ex.: Quero uma coluna Revisão entre Fazendo e Feito, com a mesma cor de Bloqueado…" />
        </Field>
        <p className="text-xs text-muted">
          O agente não mexe no core (login, permissões, pipeline, dependências). O teste é na homologação, com banco vazio;
          nada vai para a produção sem a sua aprovação.
        </p>
        <Notice msg={msg} onClose={() => setMsg(null)} />
        <div className="flex justify-end gap-2">
          <Button variant="ghost" onClick={onClose}>Cancelar</Button>
          <Button disabled={busy || titulo.trim().length < 3 || !texto.trim()} onClick={criar}>Pedir ao agente</Button>
        </div>
      </div>
    </Modal>
  );
}
