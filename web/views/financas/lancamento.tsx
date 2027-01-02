"use client";

import { useEffect, useState } from "react";
import { Button, Field, inputCls, Modal, Notice, useAction } from "@/components/ui";
import { api } from "@/lib/api";
import { brl, hojeSp, lerCentavos, paraCampo, type Conta, type Transacao } from "./tipos";

/** Modal de lançamento manual (novo ou edição), como em p1-lancamento-manual do protótipo. */
export function LancamentoModal({ editar, onClose, onSaved }: { editar?: Transacao; onClose: () => void; onSaved: () => void }) {
  const [contas, setContas] = useState<Conta[] | null>(null);
  const [sentido, setSentido] = useState<"SAIDA" | "ENTRADA">(editar?.sentido ?? "SAIDA");
  const [valor, setValor] = useState(editar ? paraCampo(editar.valorCents) : "");
  const [data, setData] = useState(editar?.data ?? hojeSp());
  const [descricao, setDescricao] = useState(editar?.descricao ?? "");
  const [contaId, setContaId] = useState<number | "">(editar?.contaId ?? "");
  const [obs, setObs] = useState(editar?.observacao ?? "");
  const [nova, setNova] = useState<{ nome: string; saldo: string } | null>(null);
  const acao = useAction();

  async function carregar(escolher?: number) {
    const r = await acao.run(() => api<{ contas: Conta[] }>("financas/extrato"));
    if (!r) return;
    const manuais = r.contas.filter((c) => c.tipo === "MANUAL");
    setContas(manuais);
    setContaId((atual) => escolher ?? (atual || manuais[0]?.id || ""));
    if (!manuais.length) setNova({ nome: "Dinheiro", saldo: "0,00" });
  }
  useEffect(() => { carregar(); }, []); // eslint-disable-line react-hooks/exhaustive-deps

  async function criarConta() {
    const saldo = lerCentavos(nova?.saldo || "0");
    if (saldo === null) return acao.setMsg({ kind: "err", text: "Saldo inicial inválido." });
    const r = await acao.run(() => api<{ id: number }>("financas/contas", { method: "POST", body: JSON.stringify({ nome: nova?.nome, saldoInicialCents: saldo }) }));
    if (r) { setNova(null); onSaved(); await carregar(r.id); }
  }

  async function salvar(outro: boolean) {
    const cents = lerCentavos(valor);
    if (cents === null || cents <= 0) return acao.setMsg({ kind: "err", text: "Informe um valor maior que zero (ex.: 35,00)." });
    if (!contaId) return acao.setMsg({ kind: "err", text: "Crie ou escolha uma conta manual." });
    const body = JSON.stringify({ contaId, data, descricao, valorCents: cents, sentido, observacao: obs });
    const r = await acao.run(
      () => api(editar ? `financas/lancamentos/${editar.id}` : "financas/lancamentos", { method: editar ? "PUT" : "POST", body }),
      "Lançamento salvo.",
    );
    if (!r) return;
    onSaved();
    if (!outro) return onClose();
    setValor(""); setDescricao(""); setObs("");
    await carregar(Number(contaId));
    acao.setMsg({ kind: "ok", text: "Lançamento salvo." });
  }

  const conta = contas?.find((c) => c.id === contaId);
  return (
    <Modal title={editar ? "Editar lançamento manual" : "Novo lançamento manual"} onClose={onClose}>
      <div className="space-y-3.5">
        <div className="grid grid-cols-2 rounded-[10px] border border-line bg-raised p-[3px]">
          {(["SAIDA", "ENTRADA"] as const).map((s) => (
            <button key={s} type="button" aria-pressed={sentido === s} onClick={() => setSentido(s)}
              className={`h-8 rounded-[7px] text-[13px] font-semibold ${sentido === s ? `bg-panel shadow ${s === "SAIDA" ? "text-danger" : "text-ok"}` : "text-muted"}`}>
              {s === "SAIDA" ? "Saída" : "Entrada"}
            </button>
          ))}
        </div>
        <div className="grid grid-cols-2 gap-3">
          <Field label="Valor (R$)"><input className={`${inputCls} font-mono`} inputMode="decimal" placeholder="0,00" value={valor} onChange={(e) => setValor(e.target.value)} /></Field>
          <Field label="Data"><input type="date" className={inputCls} value={data} onChange={(e) => setData(e.target.value)} /></Field>
        </div>
        <Field label="Descrição"><input className={inputCls} maxLength={300} value={descricao} onChange={(e) => setDescricao(e.target.value)} /></Field>
        <div>
          <Field label="Conta" hint={conta ? `saldo ${brl(conta.saldoCents)}` : undefined}>
            <select className={inputCls} value={contaId} onChange={(e) => setContaId(Number(e.target.value) || "")}>
              {!contas?.length && <option value="">Nenhuma conta manual</option>}
              {contas?.map((c) => <option key={c.id} value={c.id}>{c.nome}</option>)}
            </select>
          </Field>
          {!nova ? (
            <button type="button" className="mt-1.5 text-xs font-semibold text-accent" onClick={() => setNova({ nome: "", saldo: "0,00" })}>+ Criar conta manual (ex.: Vale-refeição)</button>
          ) : (
            <div className="mt-2 flex flex-wrap items-end gap-2 rounded-lg border border-dashed border-line p-3">
              <Field label="Nome da conta" className="min-w-32 flex-1"><input className={inputCls} maxLength={60} value={nova.nome} onChange={(e) => setNova({ ...nova, nome: e.target.value })} /></Field>
              <Field label="Saldo inicial (R$)" className="w-32"><input className={inputCls} inputMode="decimal" value={nova.saldo} onChange={(e) => setNova({ ...nova, saldo: e.target.value })} /></Field>
              <Button size="sm" disabled={acao.busy} onClick={criarConta}>Criar conta</Button>
            </div>
          )}
        </div>
        <Field label="Observação (opcional)"><textarea className={inputCls} rows={2} maxLength={500} placeholder="Algo para lembrar depois…" value={obs} onChange={(e) => setObs(e.target.value)} /></Field>
        <p className="rounded-[10px] bg-raised px-3 py-2.5 text-xs leading-relaxed text-muted">
          Pagou no cartão ou Pix? Não precisa lançar: a compra já vem do banco. Use o manual para dinheiro e contas fora do Open Finance.
        </p>
        <Notice msg={acao.msg} />
        <div className="flex flex-wrap justify-end gap-2">
          <Button size="sm" variant="ghost" onClick={onClose}>Cancelar</Button>
          {!editar && <Button size="sm" variant="outline" disabled={acao.busy} onClick={() => salvar(true)}>Salvar e lançar outro</Button>}
          <Button size="sm" disabled={acao.busy} onClick={() => salvar(false)}>Salvar</Button>
        </div>
      </div>
    </Modal>
  );
}
