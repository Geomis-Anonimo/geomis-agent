"use client";

import { useEffect, useState } from "react";
import { Empty, Notice, useAction } from "@/components/ui";
import { api } from "@/lib/api";
import { Kpi, Logo } from "./componentes";
import { brl, dataBr, dataHora, type Investimento } from "./tipos";

const CORES = ["bg-accent", "bg-ok", "bg-warn", "bg-danger", "bg-faint"];

function classe(i: Investimento) {
  if (/RETIREMENT|PGBL|VGBL/.test(i.subtipo ?? "")) return "Previdência";
  return { FIXED_INCOME: "Renda fixa", MUTUAL_FUND: "Fundos", EQUITY: "Ações", ETF: "ETF", COE: "COE" }[i.tipo] ?? "Outros";
}

export function InvestimentosView({ versao }: { versao: number }) {
  const [lista, setLista] = useState<Investimento[] | null>(null);
  const { msg, run } = useAction();
  useEffect(() => { run(() => api<Investimento[]>("financas/investimentos")).then((r) => r && setLista(r)); }, [versao]); // eslint-disable-line react-hooks/exhaustive-deps

  if (!lista?.length) return <div className="p-4"><Notice msg={msg} />{lista && <Empty>Nenhum investimento informado pelos bancos.</Empty>}</div>;
  const total = lista.reduce((s, i) => s + i.brutoCents, 0);
  const grupos = [...lista.reduce((m, i) => {
    const g = m.get(classe(i)) ?? { soma: 0, n: 0 };
    return m.set(classe(i), { soma: g.soma + i.brutoCents, n: g.n + 1 });
  }, new Map<string, { soma: number; n: number }>())].sort((a, b) => b[1].soma - a[1].soma);
  const pct = (v: number) => (total ? Math.round((v * 100) / total) : 0);
  const instituicoes = new Set(lista.map((i) => i.instituicao)).size;

  return (
    <div className="thin-scroll h-full overflow-y-auto">
      <div className="flex flex-wrap items-end gap-4 px-4 pb-4 pt-5">
        <div>
          <div className="mb-2 font-mono text-[11px] uppercase text-faint">Total investido · {instituicoes} {instituicoes === 1 ? "instituição" : "instituições"}</div>
          <span className="font-display text-[34px] font-semibold leading-none">{brl(total)}</span>
        </div>
        <div className="ml-auto text-right">
          <div className="font-mono text-[11px] text-faint">última leitura {dataHora(lista[0].lidoEm)}</div>
          <div className="mt-1.5 text-xs text-muted">somente leitura · valores informados pelo banco</div>
        </div>
      </div>
      <div className="px-4 pb-4">
        <div className="flex h-2 overflow-hidden rounded-full bg-raised">
          {grupos.map(([nome, g], i) => <span key={nome} className={CORES[i % CORES.length]} style={{ width: `${pct(g.soma)}%` }} />)}
        </div>
        <div className="mt-2.5 flex flex-wrap gap-4 text-xs text-muted">
          {grupos.map(([nome, g], i) => <span key={nome} className="flex items-center gap-1.5"><i className={`h-2 w-2 rounded-sm ${CORES[i % CORES.length]}`} />{nome} {pct(g.soma)}%</span>)}
        </div>
      </div>
      <div className="grid grid-cols-1 gap-3 px-4 pb-4 @2xl:grid-cols-3">
        {grupos.map(([nome, g]) => <Kpi key={nome} label={nome} value={brl(g.soma)} note={`${g.n} ${g.n === 1 ? "produto" : "produtos"}`} />)}
      </div>
      <div className="overflow-x-auto border-t border-line">
        <table className="w-full min-w-[640px] text-[13px]">
          <thead>
            <tr className="border-b border-line font-mono text-[10.5px] uppercase tracking-wide text-faint">
              {["Produto", "Tipo", "Instituição", "Saldo bruto", "Saldo líquido", "Vencimento"].map((h, i) => (
                <th key={h} className={`px-4 py-2.5 font-semibold ${i > 2 ? "text-right" : "text-left"}`}>{h}</th>
              ))}
            </tr>
          </thead>
          <tbody>
            {lista.map((i) => (
              <tr key={i.id} className="border-b border-line">
                <td className="px-4 py-3 font-semibold">{i.nome}</td>
                <td className="px-4 py-3">{classe(i)}</td>
                <td className="px-4 py-3"><span className="flex items-center gap-2"><Logo nome={i.instituicao} />{i.instituicao}</span></td>
                <td className="px-4 py-3 text-right font-mono">{brl(i.brutoCents)}</td>
                <td className="px-4 py-3 text-right font-mono">{brl(i.liquidoCents)}</td>
                <td className="px-4 py-3 text-right font-mono">{i.vencimento ? dataBr(i.vencimento) : "—"}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <p className="px-4 py-3.5 text-[11.5px] text-faint">Na primeira conexão o banco só envia os produtos abertos. Resgates e aplicações aparecem no extrato da conta.</p>
    </div>
  );
}
