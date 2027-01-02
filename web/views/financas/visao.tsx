"use client";

import { Empty } from "@/components/ui";
import { AccountCard, Cartao, Kpi, Logo, SOFT_WARN, TxRow } from "./componentes";
import { brl, diaMes, hora, type Conta, type Visao } from "./tipos";

function card(c: Conta, ultimaSync: string | null) {
  const manual = c.tipo === "MANUAL";
  const warn = !manual && c.estado !== "ok" && c.estado !== "aguardando";
  return (
    <AccountCard
      key={c.id}
      nome={manual ? c.nome : (c.conexao ?? c.nome)}
      tipo={manual ? "Conta manual" : `${c.tipo === "CREDIT" ? "Cartão de crédito" : c.subtipo === "SAVINGS_ACCOUNT" ? "Poupança" : "Conta corrente"} · Open Finance`}
      saldoCents={c.tipo === "CREDIT" ? -c.saldoCents : c.saldoCents}
      estado={manual ? "manual" : warn ? "warn" : "ok"}
      rodape={manual ? "Lançamentos manuais" : warn ? "Verificar no Passport" : c.estado === "aguardando" ? "Sincronizando" : ultimaSync ? `Sincronizado às ${hora(ultimaSync)}` : "Sincronizado"}
      sub={manual ? `saldo inicial ${brl(c.saldoInicialCents)}` : c.bloqueadoCents ? `bloq. ${brl(c.bloqueadoCents)}` : c.numero ? `final ${c.numero}` : undefined}
    />
  );
}

export function VisaoGeral({ v, onExtrato, onConfig }: { v: Visao; onExtrato: () => void; onConfig: () => void }) {
  return (
    <div className="space-y-3 p-4 @3xl:px-5">
      {v.avisos.map((a) => (
        <div key={a.id} className={`flex flex-wrap items-center gap-2.5 rounded-[10px] px-3.5 py-2.5 text-[13px] ${SOFT_WARN}`}>
          <span><b>{a.apelido}</b>: {a.mensagem ?? "sem dados. Reconecte no Pluggy Passport."}</span>
          <button className="ml-auto font-semibold" onClick={onConfig}>Como reconectar →</button>
        </div>
      ))}
      {!v.configurado && !v.contas.length && (
        <Empty>Conecte o Open Finance em Configuração, ou crie um lançamento manual para começar.</Empty>
      )}
      <div className="grid grid-cols-2 gap-3 @3xl:grid-cols-4">
        <Kpi label="Saldo total" value={brl(v.saldoCents)} note={`${v.contas.length} ${v.contas.length === 1 ? "conta" : "contas"}${v.bloqueadoCents ? ` · ${brl(v.bloqueadoCents)} bloqueado` : ""}`} />
        <Kpi label="Entradas no mês" value={brl(v.entradasMesCents)} tone="good" />
        <Kpi label="Saídas no mês" value={brl(v.saidasMesCents)} note={`${v.transacoesMes} transações no mês`} />
        <Kpi label="Faturas atuais (estimadas)" value={brl(v.faturasCents)} note="fatura aberta não vem do banco" tone="warn" />
      </div>
      {v.contas.length > 0 && <div className="grid grid-cols-1 gap-3 @lg:grid-cols-2 @4xl:grid-cols-4">{v.contas.map((c) => card(c, v.ultimaSync))}</div>}
      <div className="grid grid-cols-1 items-start gap-3 @4xl:grid-cols-[1.7fr_1fr]">
        <Cartao titulo="Últimas transações" extra={<><span className="font-mono text-[11px] text-faint">todas as contas</span><button className="ml-auto text-xs font-semibold text-accent" onClick={onExtrato}>Ver extrato →</button></>}>
          {v.ultimas.length ? v.ultimas.map((t) => <TxRow key={t.id} t={t} />) : <p className="p-4 text-sm text-faint">Nada por aqui ainda.</p>}
        </Cartao>
        <Cartao titulo="Cartões" extra={<span className="font-mono text-[11px] text-faint">fatura atual estimada</span>}>
          {v.cartoes.map((c) => (
            <div key={c.contaId} className="flex items-center gap-2.5 border-b border-line px-4 py-3">
              <Logo nome={c.nome} />
              <div className="min-w-0 flex-1">
                <b className="text-[13px]">{c.nome}{c.numero ? ` final ${c.numero}` : ""}</b>
                <div className="mt-1 font-mono text-[11px] text-faint">
                  {[c.fechaEm && `fecha ${diaMes(c.fechaEm)}`, c.venceEm && `vence ${diaMes(c.venceEm)}`].filter(Boolean).join(" · ") || "datas não informadas"}
                </div>
              </div>
              <b className="font-mono text-[13px] font-semibold">{brl(c.estimadaCents)}</b>
            </div>
          ))}
          <p className="px-4 py-3 text-xs leading-relaxed text-muted">
            A fatura aberta não vem do banco pelo Open Finance: o valor é a soma das compras do cartão ainda sem fatura. A fatura oficial aparece quando fecha.
          </p>
        </Cartao>
      </div>
    </div>
  );
}
