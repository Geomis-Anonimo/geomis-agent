"use client";

import { useEffect, useState } from "react";
import { Badge, Empty, Notice, useAction } from "@/components/ui";
import { api } from "@/lib/api";
import { Kpi, Logo, TxRow } from "./componentes";
import { brl, dataBr, diaMes, diasEntre, hojeSp, mesAno, type Fatura, type FaturaDetalhe } from "./tipos";

const chave = (f: Fatura) => `${f.contaId}:${f.id ?? "aberta"}`;
const titulo = (f: Fatura) => {
  const ref = f.vencimento ?? f.fechaEm;
  return f.estimada && !ref ? "Fatura aberta" : mesAno(ref ?? hojeSp()).replace(" de ", "/");
};
const datas = (f: Fatura) =>
  [f.fechaEm && `fecha ${diaMes(f.fechaEm)}`, f.vencimento && `${f.vencimento < hojeSp() ? "venceu" : "vence"} ${diaMes(f.vencimento)}`].filter(Boolean).join(" · ");
const selo = (f: Fatura) =>
  f.estimada ? <Badge tone="warn">Estimada</Badge> : f.vencimento && f.vencimento >= hojeSp() ? <Badge tone="accent">A vencer</Badge> : <Badge>Fechada</Badge>;

export function FaturasView({ versao }: { versao: number }) {
  const [lista, setLista] = useState<Fatura[] | null>(null);
  const [sel, setSel] = useState<string | null>(null);
  const [detalhe, setDetalhe] = useState<FaturaDetalhe | null>(null);
  const { msg, run } = useAction();

  useEffect(() => {
    run(() => api<Fatura[]>("financas/faturas")).then((r) => {
      if (!r) return;
      setLista(r);
      setSel((s) => (s && r.some((f) => chave(f) === s) ? s : r[0] ? chave(r[0]) : null));
    });
  }, [versao]); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => {
    if (!sel) return;
    const [conta, fatura] = sel.split(":");
    run(() => api<FaturaDetalhe>(`financas/fatura?conta=${conta}${fatura === "aberta" ? "" : `&fatura=${fatura}`}`)).then((r) => r && setDetalhe(r));
  }, [sel, versao]); // eslint-disable-line react-hooks/exhaustive-deps

  if (lista && !lista.length) return <div className="p-4"><Empty>Nenhum cartão sincronizado.</Empty></div>;
  const f = detalhe?.fatura;
  const variacao = detalhe?.anteriorCents && f ? Math.round(((f.totalCents - detalhe.anteriorCents) * 100) / detalhe.anteriorCents) : null;
  return (
    <div className="flex h-full min-h-0 flex-col @3xl:flex-row">
      <div className="thin-scroll max-h-56 shrink-0 overflow-y-auto border-b border-line p-2 @3xl:max-h-none @3xl:w-80 @3xl:border-b-0 @3xl:border-r">
        {lista?.map((x, i) => (
          <div key={chave(x)}>
            {lista[i - 1]?.contaId !== x.contaId && (
              <div className="flex items-center gap-2 px-3 pb-1.5 pt-3 font-mono text-[11px] font-semibold uppercase tracking-wide text-faint">
                <Logo nome={x.conta} />{x.conta}{x.numero ? ` final ${x.numero}` : ""}
              </div>
            )}
            <button onClick={() => setSel(chave(x))} className={`flex w-full items-center gap-2.5 rounded-[10px] border px-3.5 py-3 text-left text-[13px] ${sel === chave(x) ? "border-accent bg-accent-soft" : "border-transparent hover:bg-raised"}`}>
              <span className="min-w-0 flex-1"><b className="font-semibold">{titulo(x)}</b><span className="mt-1 block font-mono text-[11px] text-faint">{datas(x)}</span></span>
              <span className="text-right"><span className="block font-mono font-semibold">{brl(x.totalCents)}</span><span className="mt-1 block">{selo(x)}</span></span>
            </button>
          </div>
        ))}
        <p className="px-2.5 py-3 text-[11.5px] leading-relaxed text-faint">Pelo Open Finance, a fatura só aparece quando fecha ou vence. A do mês corrente é uma estimativa do Geomis.</p>
      </div>
      <div className="flex min-h-0 min-w-0 flex-1 flex-col">
        <div className="px-4 pt-3"><Notice msg={msg} /></div>
        {detalhe && f && (
          <>
            <div className="flex flex-wrap items-end gap-4 px-4 pb-3.5">
              <div>
                <div className="mb-2 font-mono text-[11px] uppercase text-faint">{f.conta}{f.numero ? ` final ${f.numero}` : ""} · {titulo(f)}</div>
                <span className="font-display text-3xl font-semibold">{brl(f.totalCents)}</span>
              </div>
              {f.estimada ? <Badge tone="warn">Estimada · fatura ainda aberta</Badge> : selo(f)}
              <div className="ml-auto text-right">
                <div className="font-mono text-[11px] text-faint">
                  {f.estimada && f.fechaEm ? `fecha em ${diasEntre(hojeSp(), f.fechaEm)} dias` : f.vencimento ? `vencimento ${dataBr(f.vencimento)}` : ""}
                </div>
                <div className="mt-1.5 text-xs text-muted">{detalhe.compras} compras · {detalhe.parceladas} parceladas</div>
                {f.minimoCents != null && <div className="mt-1 text-xs text-muted">mínimo {brl(f.minimoCents)}</div>}
              </div>
            </div>
            <div className="grid grid-cols-1 gap-3 px-4 pb-3.5 @2xl:grid-cols-3">
              <Kpi label="Maior categoria" value={detalhe.maiorCategoria ?? "—"} note={detalhe.maiorCategoria ? brl(detalhe.maiorCategoriaCents) : "sem categoria"} />
              <Kpi label="Parcelas de compras antigas" value={brl(detalhe.parcelasAntigasCents)} note={`${detalhe.parcelasAntigas} parcelas nesta fatura`} />
              <Kpi label="Comparado à anterior" value={variacao === null ? "—" : `${variacao > 0 ? "+" : "−"} ${Math.abs(variacao)}%`} tone={variacao !== null && variacao < 0 ? "good" : undefined} />
            </div>
            <div className="thin-scroll min-h-0 flex-1 overflow-y-auto border-t border-line">
              {detalhe.itens.map((t) => <TxRow key={t.id} t={t} />)}
              {!detalhe.itens.length && <p className="p-4 text-sm text-faint">O banco não ligou transações a esta fatura.</p>}
            </div>
          </>
        )}
      </div>
    </div>
  );
}
