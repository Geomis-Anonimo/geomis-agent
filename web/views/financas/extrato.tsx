"use client";

import { Fragment, useCallback, useEffect, useState } from "react";
import { Badge, Button, Empty, inputCls, Notice, useAction } from "@/components/ui";
import { api } from "@/lib/api";
import { TxRow } from "./componentes";
import { LancamentoModal } from "./lancamento";
import { brl, comSinal, dataBr, dataHora, diaSemana, hojeSp, hora, nomeConta, rotuloTransacao, somarDias, type Extrato, type Transacao } from "./tipos";

type Filtros = { periodo: string; de: string; ate: string; conta: string; sentido: string; situacao: string; fonte: string; q: string };
const INICIAL: Filtros = { periodo: "90", de: "", ate: "", conta: "", sentido: "", situacao: "", fonte: "", q: "" };

function intervalo(f: Filtros): { de: string; ate: string } {
  const hoje = hojeSp();
  if (f.periodo === "tudo") return { de: "", ate: "" };
  if (f.periodo === "datas") return { de: f.de, ate: f.ate };
  if (f.periodo === "mes") return { de: `${hoje.slice(0, 8)}01`, ate: hoje };
  return { de: somarDias(hoje, -Number(f.periodo)), ate: hoje };
}

export function ExtratoView({ versao, onMudou, onNovo }: { versao: number; onMudou: () => void; onNovo: () => void }) {
  const [f, setF] = useState<Filtros>(INICIAL);
  const [pagina, setPagina] = useState(1);
  const [dados, setDados] = useState<Extrato | null>(null);
  const [sel, setSel] = useState<Transacao | null>(null);
  const [editar, setEditar] = useState<Transacao | null>(null);
  const { msg, run, setMsg } = useAction();

  const carregar = useCallback(async () => {
    const p = new URLSearchParams();
    const { de, ate } = intervalo(f);
    for (const [k, v] of Object.entries({ de, ate, conta: f.conta, sentido: f.sentido, situacao: f.situacao, fonte: f.fonte, q: f.q.trim() })) if (v) p.set(k, v);
    p.set("pagina", String(pagina));
    const r = await run(() => api<Extrato>(`financas/extrato?${p}`));
    if (r) {
      setDados(r);
      setSel((s) => (s ? (r.itens.find((t) => t.id === s.id) ?? null) : null));
    }
  }, [f, pagina]); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { const t = setTimeout(carregar, 250); return () => clearTimeout(t); }, [carregar, versao]);

  const mudar = (p: Partial<Filtros>) => { setF((a) => ({ ...a, ...p })); setPagina(1); };
  const sel_ = (rotulo: string, valor: string, chave: keyof Filtros, opcoes: [string, string][]) => (
    <label className="flex h-8 items-center gap-1.5 rounded-lg border border-line bg-raised pl-3 text-xs text-muted">
      {rotulo}
      <select className="h-full max-w-48 rounded-lg bg-raised pr-1 font-semibold text-ink outline-none" value={valor} onChange={(e) => mudar({ [chave]: e.target.value })}>
        {opcoes.map(([v, t]) => <option key={v} value={v}>{t}</option>)}
      </select>
    </label>
  );
  const de = intervalo(f);
  const fim = dados ? Math.min(dados.total, dados.pagina * dados.porPagina) : 0;

  return (
    <div className="flex h-full min-h-0">
      <div className="thin-scroll flex min-w-0 flex-1 flex-col overflow-y-auto @3xl:overflow-hidden">
        <div className="flex flex-wrap items-center gap-2.5 px-4 pt-4">
          <span className="font-display text-2xl font-semibold">Extrato</span>
          <span className="font-mono text-[11px] text-faint">{dados ? `${dados.total} transações` : ""}{de.de ? ` · ${dataBr(de.de)} a ${de.ate ? dataBr(de.ate) : "hoje"}` : ""}</span>
          <Button size="sm" variant="outline" className="ml-auto" onClick={onNovo}>+ Lançamento manual</Button>
        </div>
        <div className="flex flex-wrap gap-2 px-4 py-3">
          {sel_("Período", f.periodo, "periodo", [["7", "Últimos 7 dias"], ["30", "Últimos 30 dias"], ["mes", "Este mês"], ["90", "Últimos 90 dias"], ["tudo", "Tudo"], ["datas", "Escolher datas"]])}
          {f.periodo === "datas" && (
            <>
              <input type="date" aria-label="De" className={`${inputCls} !w-auto !py-1 !text-xs`} value={f.de} onChange={(e) => mudar({ de: e.target.value })} />
              <input type="date" aria-label="Até" className={`${inputCls} !w-auto !py-1 !text-xs`} value={f.ate} onChange={(e) => mudar({ ate: e.target.value })} />
            </>
          )}
          {sel_("Conta", f.conta, "conta", [["", `Todas (${dados?.contas.length ?? 0})`], ...(dados?.contas.map((c): [string, string] => [String(c.id), nomeConta(c)]) ?? [])])}
          {sel_("Tipo", f.sentido, "sentido", [["", "Todos"], ["ENTRADA", "Entradas"], ["SAIDA", "Saídas"]])}
          {sel_("Origem", f.fonte, "fonte", [["", "Todas"], ["pluggy", "Pluggy"], ["manual", "Manual"]])}
          {sel_("Status", f.situacao, "situacao", [["", "Todos"], ["LANCADA", "Lançadas"], ["PENDENTE", "Pendentes"]])}
          <input className={`${inputCls} !w-auto min-w-52 flex-1 !py-1 !text-xs`} maxLength={100} placeholder="Buscar na descrição…" aria-label="Buscar na descrição" value={f.q} onChange={(e) => mudar({ q: e.target.value })} />
        </div>
        {dados && (
          <div className="flex flex-wrap gap-x-4 gap-y-1 px-4 pb-3 text-xs text-muted">
            <span>Saídas no filtro <b className="font-mono text-ink">{brl(dados.saidasCents)}</b></span>
            <span>Entradas <b className="font-mono text-ok">{brl(dados.entradasCents)}</b></span>
            <span>Saldo <b className="font-mono text-ink">{brl(dados.saldoCents)}</b></span>
            <span>Pendentes <b className="font-mono text-warn">{dados.pendentes}</b></span>
          </div>
        )}
        <div className="px-4"><Notice msg={msg} onClose={() => setMsg(null)} /></div>
        <div className="thin-scroll shrink-0 border-t border-line @3xl:min-h-0 @3xl:flex-1 @3xl:shrink @3xl:overflow-y-auto">
          {dados && !dados.itens.length && <div className="p-4"><Empty>Nenhuma transação com esse filtro.</Empty></div>}
          {dados?.itens.map((t, i) => (
            <Fragment key={t.id}>
              {dados.itens[i - 1]?.data !== t.data && (
                <div className="flex justify-between bg-ground px-4 pb-1.5 pt-2.5 font-mono text-[11px] font-semibold uppercase tracking-wide text-faint">
                  <span>{diaSemana(t.data)}</span><span>{brl(dados.dias[t.data] ?? 0)}</span>
                </div>
              )}
              <TxRow t={t} ativa={sel?.id === t.id} onClick={() => setSel(t)} />
            </Fragment>
          ))}
        </div>
        {dados && dados.total > 0 && (
          <div className="flex items-center gap-2.5 border-t border-line px-4 py-2.5">
            <span className="font-mono text-[11px] text-faint">mostrando {(dados.pagina - 1) * dados.porPagina + 1}–{fim} de {dados.total}</span>
            <Button size="sm" variant="ghost" className="ml-auto" disabled={pagina <= 1} onClick={() => setPagina(pagina - 1)}>← Anterior</Button>
            <Button size="sm" variant="outline" disabled={fim >= dados.total} onClick={() => setPagina(pagina + 1)}>Próxima →</Button>
          </div>
        )}
      </div>
      {sel && <Detalhe key={sel.id} t={sel} onClose={() => setSel(null)} onEditar={() => setEditar(sel)} onMudou={() => { carregar(); onMudou(); }} />}
      {editar && <LancamentoModal editar={editar} onClose={() => setEditar(null)} onSaved={() => { carregar(); onMudou(); }} />}
    </div>
  );
}

function Detalhe({ t, onClose, onEditar, onMudou }: { t: Transacao; onClose: () => void; onEditar: () => void; onMudou: () => void }) {
  const [obs, setObs] = useState(t.observacao ?? "");
  const { busy, msg, run } = useAction();
  const manual = t.origem === "manual";
  const linha = (rotulo: string, valor: string) => (
    <div className="flex justify-between gap-3 border-b border-line py-2 text-[13px]"><span className="text-muted">{rotulo}</span><b className="text-right font-semibold">{valor}</b></div>
  );
  async function apagar() {
    if (!window.confirm("Apagar este lançamento?")) return;
    const ok = await run(() => api(`financas/lancamentos/${t.id}`, { method: "DELETE" }));
    if (ok) { onClose(); onMudou(); }
  }
  return (
    <aside className="thin-scroll fixed inset-0 z-[70] flex flex-col overflow-y-auto bg-panel @4xl:static @4xl:z-auto @4xl:w-[340px] @4xl:shrink-0 @4xl:border-l @4xl:border-line">
      <div className="flex items-center justify-between border-b border-line px-4 py-3">
        <b className="text-[13px]">Detalhe da transação</b>
        <button onClick={onClose} aria-label="Fechar" className="text-xl leading-none text-muted">×</button>
      </div>
      <div className="space-y-1.5 px-4 pb-2 pt-4">
        <div className="flex gap-1.5">
          {t.status === "PENDENTE" && <Badge tone="warn">Pendente</Badge>}
          <Badge>{manual ? "Manual" : "Open Finance"}</Badge>
        </div>
        <b className="block break-words text-[15px]">{t.descricao}</b>
        <span className="block font-display text-[28px] font-semibold leading-tight">{comSinal(t)}</span>
      </div>
      <div className="px-4">
        {linha("Data", `${dataBr(t.data)}${t.momento ? ` · ${hora(t.momento)}` : ""}`)}
        {linha("Conta", rotuloTransacao(t))}
        {t.contaTipo === "CREDIT" && linha("Fatura", t.faturaVencimento ? `vence em ${dataBr(t.faturaVencimento)}` : "ainda sem fatura (estimada)")}
        {t.parcelas && t.parcelas > 1 ? linha("Parcela", `${t.parcela} de ${t.parcelas}`) : null}
        {!manual && linha("Categoria", t.categoria ?? "—")}
        {linha("Origem", manual ? "Lançamento manual" : "Pluggy · Open Finance")}
        {t.sincronizadaEm && linha("Sincronizada", dataHora(t.sincronizadaEm))}
      </div>
      {t.status === "PENDENTE" && (
        <p className="mx-4 mt-3 rounded-[10px] border border-line bg-raised p-3 text-xs leading-relaxed text-muted">
          Transação <b className="text-ink">pendente</b>: quando o banco confirmar, ela vira efetivada com o mesmo registro, sem duplicar.
        </p>
      )}
      <div className="mx-4 mt-3 space-y-1.5">
        <label className="block text-xs text-muted">Observação
          <textarea className={`${inputCls} mt-1.5`} rows={3} maxLength={500} value={obs} onChange={(e) => setObs(e.target.value)} />
        </label>
        <Button size="sm" variant="outline" disabled={busy || obs === (t.observacao ?? "")}
          onClick={async () => { if (await run(() => api(`financas/transacoes/${t.id}/observacao`, { method: "PUT", body: JSON.stringify({ observacao: obs }) }), "Observação salva.")) onMudou(); }}>
          Salvar observação
        </Button>
        <Notice msg={msg} />
      </div>
      <div className="mt-auto border-t border-line px-4 py-3">
        {manual ? (
          <div className="flex gap-2"><Button size="sm" variant="outline" onClick={onEditar}>Editar</Button><Button size="sm" variant="danger" disabled={busy} onClick={apagar}>Apagar</Button></div>
        ) : (
          <p className="text-[11px] text-faint">Transações do Open Finance não podem ser editadas nem excluídas. Só a observação.</p>
        )}
      </div>
    </aside>
  );
}
