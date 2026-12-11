"use client";

import { useCallback, useEffect, useMemo, useState } from "react";
import { api, fmt, type Lembrete, type Participante, type Recorrencia } from "@/lib/api";
import { useShareContext } from "@/lib/workspace";
import { Badge, Button, Empty, Field, Modal, Notice, Toggle, ViewHeader, inputCls, useAction } from "@/components/ui";
import { Icon } from "@/components/icons";

const DIAS = [
  ["MONDAY", "Segunda"], ["TUESDAY", "Terça"], ["WEDNESDAY", "Quarta"], ["THURSDAY", "Quinta"],
  ["FRIDAY", "Sexta"], ["SATURDAY", "Sábado"], ["SUNDAY", "Domingo"],
] as const;

export function LembretesView() {
  const [items, setItems] = useState<Lembrete[]>([]);
  const [showInactive, setShowInactive] = useState(false);
  const [editing, setEditing] = useState<Lembrete | "new" | null>(null);
  const { busy, msg, setMsg, run } = useAction();

  const load = useCallback(() => api<Lembrete[]>(showInactive ? "lembretes" : "lembretes?ativo=true").then(setItems), [showInactive]);
  useEffect(() => { load().catch((e: Error) => setMsg({ kind: "err", text: e.message })); }, [load, setMsg]);

  const context = useMemo(
    () => items.map((l) => `#${l.id} ${l.titulo} — ${l.recorrenciaTexto}; próximo ${fmt(l.proximaOcorrencia)}${l.ativo ? "" : " (inativo)"}${l.contextoMd ? `; doc ${l.contextoMd}` : ""}`).join("\n"),
    [items],
  );
  useShareContext("Lembretes", context ? `Lembretes${showInactive ? "" : " ativos"}:\n${context}` : "Nenhum lembrete.");

  return (
    <div>
      <ViewHeader
        title="Lembretes"
        subtitle="Avisos por Discord, WhatsApp e push, conforme Configurações › Notificações"
        actions={
          <>
            <label className="flex items-center gap-2 text-xs text-muted">
              <Toggle checked={showInactive} onChange={setShowInactive} label="Mostrar inativos" /> Inativos
            </label>
            <Button size="sm" onClick={() => setEditing("new")}><Icon name="plus" className="h-3.5 w-3.5" /> Novo</Button>
          </>
        }
      />
      <div className="mb-3"><Notice msg={msg} onClose={() => setMsg(null)} /></div>

      {items.length === 0 ? (
        <Empty>Nenhum lembrete. Crie aqui ou peça no chat: “me lembra toda quinta às 9h da reunião X”.</Empty>
      ) : (
        <ul className="space-y-2">
          {items.map((l) => (
            <li key={l.id} className={`rounded-xl border border-line bg-panel p-3 ${l.ativo ? "" : "opacity-60"}`}>
              <div className="flex items-start gap-3">
                <div className="min-w-0 flex-1">
                  <p className="flex flex-wrap items-center gap-2 text-sm font-medium">
                    <span className="font-mono text-[11px] text-faint">#{l.id}</span>
                    <span className="truncate">{l.titulo}</span>
                    <Badge tone="accent">{l.recorrenciaTexto}</Badge>
                  </p>
                  <p className="mt-1 text-xs text-muted">
                    Próximo: <b className="text-ink">{fmt(l.proximaOcorrencia)}</b> · aviso {l.antecedenciaMin} min antes
                    {l.participantes.length > 0 && <> · 👥 {l.participantes.map((p) => p.nome).join(", ")}</>}
                  </p>
                  {(l.mensagem || l.descricao) && <p className="mt-1 line-clamp-2 text-xs text-faint">{l.mensagem || l.descricao}</p>}
                  {l.contextoMd && <p className="mt-1 font-mono text-[11px] text-faint">📄 {l.contextoMd}</p>}
                </div>
                <Toggle
                  checked={l.ativo}
                  disabled={busy}
                  label="Ativo"
                  onChange={(v) => run(async () => { await api(`lembretes/${l.id}/ativo`, { method: "PUT", body: JSON.stringify({ ativo: v }) }); await load(); })}
                />
              </div>
              <div className="mt-2 flex flex-wrap gap-1.5">
                <Button size="sm" variant="ghost" disabled={busy} onClick={() => setEditing(l)}><Icon name="edit" className="h-3.5 w-3.5" /> Editar</Button>
                <Button
                  size="sm" variant="ghost" disabled={busy}
                  onClick={() => run(async () => {
                    const r = await api<{ enviado: boolean }>(`lembretes/${l.id}/testar`, { method: "POST" });
                    if (!r.enviado) throw new Error("Nenhum canal confirmou o envio.");
                  }, "Aviso de teste enviado.")}
                >
                  Testar aviso
                </Button>
                <Button
                  size="sm" variant="ghost" disabled={busy}
                  onClick={() => confirm(`Apagar o lembrete "${l.titulo}"?`) && run(async () => { await api(`lembretes/${l.id}`, { method: "DELETE" }); await load(); }, "Lembrete apagado.")}
                >
                  <Icon name="trash" className="h-3.5 w-3.5" /> Apagar
                </Button>
              </div>
            </li>
          ))}
        </ul>
      )}

      {editing && (
        <LembreteForm
          initial={editing === "new" ? null : editing}
          onClose={() => setEditing(null)}
          onSaved={async (text) => { setEditing(null); setMsg({ kind: "ok", text }); await load(); }}
        />
      )}
    </div>
  );
}

function LembreteForm({ initial, onClose, onSaved }: { initial: Lembrete | null; onClose: () => void; onSaved: (msg: string) => void }) {
  const [titulo, setTitulo] = useState(initial?.titulo ?? "");
  const [mensagem, setMensagem] = useState(initial?.mensagem ?? "");
  const [rec, setRec] = useState<Recorrencia>(initial?.recorrencia ?? { tipo: "UNICA", dataHora: "" });
  const [antecedencia, setAntecedencia] = useState(initial?.antecedenciaMin ?? 5);
  const [contextoMd, setContextoMd] = useState(initial?.contextoMd ?? "");
  const [participantes, setParticipantes] = useState<Participante[]>(initial?.participantes ?? []);
  const { busy, msg, run } = useAction();

  function submit(e: React.FormEvent) {
    e.preventDefault();
    const recorrencia: Recorrencia = {
      tipo: rec.tipo,
      dataHora: rec.tipo === "UNICA" && rec.dataHora ? (rec.dataHora.length === 16 ? rec.dataHora + ":00" : rec.dataHora) : null,
      hora: rec.tipo !== "UNICA" ? rec.hora ?? null : null,
      diaSemana: rec.tipo === "SEMANAL" ? rec.diaSemana ?? "MONDAY" : null,
      diaMes: rec.tipo === "MENSAL" ? rec.diaMes ?? 1 : null,
    };
    const body = JSON.stringify({
      titulo, mensagem: mensagem || null, recorrencia, antecedenciaMin: antecedencia,
      contextoMd: contextoMd || null, participantes: participantes.filter((p) => p.nome.trim()),
    });
    run(async () => {
      if (initial) await api(`lembretes/${initial.id}`, { method: "PUT", body });
      else await api("lembretes", { method: "POST", body });
      onSaved(initial ? "Lembrete atualizado." : "Lembrete criado.");
    });
  }

  return (
    <Modal title={initial ? `Editar lembrete #${initial.id}` : "Novo lembrete"} onClose={onClose}>
      <form onSubmit={submit} className="space-y-3">
        <Field label="Título"><input required maxLength={200} value={titulo} onChange={(e) => setTitulo(e.target.value)} className={inputCls} /></Field>
        <Field label="Mensagem do aviso" hint="Linguagem natural: assunto, pendências, quem participa.">
          <textarea rows={3} maxLength={4000} value={mensagem} onChange={(e) => setMensagem(e.target.value)} className={inputCls} />
        </Field>
        <div className="grid gap-3 sm:grid-cols-2">
          <Field label="Repetição">
            <select value={rec.tipo} onChange={(e) => setRec({ ...rec, tipo: e.target.value as Recorrencia["tipo"] })} className={inputCls}>
              <option value="UNICA">Uma vez</option>
              <option value="DIARIA">Todo dia</option>
              <option value="SEMANAL">Toda semana</option>
              <option value="MENSAL">Todo mês</option>
            </select>
          </Field>
          {rec.tipo === "UNICA" ? (
            <Field label="Data e hora">
              <input type="datetime-local" required value={(rec.dataHora ?? "").slice(0, 16)} onChange={(e) => setRec({ ...rec, dataHora: e.target.value })} className={inputCls} />
            </Field>
          ) : (
            <Field label="Hora">
              <input type="time" required value={(rec.hora ?? "").slice(0, 5)} onChange={(e) => setRec({ ...rec, hora: e.target.value })} className={inputCls} />
            </Field>
          )}
          {rec.tipo === "SEMANAL" && (
            <Field label="Dia da semana">
              <select value={rec.diaSemana ?? "MONDAY"} onChange={(e) => setRec({ ...rec, diaSemana: e.target.value })} className={inputCls}>
                {DIAS.map(([v, l]) => <option key={v} value={v}>{l}</option>)}
              </select>
            </Field>
          )}
          {rec.tipo === "MENSAL" && (
            <Field label="Dia do mês" hint="Se o mês não tiver o dia, cai no último.">
              <input type="number" min={1} max={31} required value={rec.diaMes ?? 1} onChange={(e) => setRec({ ...rec, diaMes: Number(e.target.value) })} className={inputCls} />
            </Field>
          )}
          <Field label="Avisar quantos minutos antes">
            <input type="number" min={0} max={10080} value={antecedencia} onChange={(e) => setAntecedencia(Number(e.target.value))} className={inputCls} />
          </Field>
          <Field label="Documento de contexto (.md)">
            <input maxLength={500} value={contextoMd} onChange={(e) => setContextoMd(e.target.value)} placeholder="guardian/projects/x/README.md" className={inputCls} />
          </Field>
        </div>
        <div>
          <span className="mb-1 block text-xs font-medium text-muted">Participantes</span>
          <div className="space-y-1.5">
            {participantes.map((p, i) => (
              <div key={i} className="flex gap-2">
                <input placeholder="Nome" maxLength={80} value={p.nome} onChange={(e) => setParticipantes(participantes.map((x, j) => (j === i ? { ...x, nome: e.target.value } : x)))} className={inputCls} />
                <input placeholder="Detalhe (empresa, cargo)" maxLength={120} value={p.detalhe ?? ""} onChange={(e) => setParticipantes(participantes.map((x, j) => (j === i ? { ...x, detalhe: e.target.value } : x)))} className={inputCls} />
                <Button type="button" variant="ghost" size="sm" onClick={() => setParticipantes(participantes.filter((_, j) => j !== i))} aria-label="Remover"><Icon name="close" className="h-3.5 w-3.5" /></Button>
              </div>
            ))}
            <Button type="button" variant="outline" size="sm" onClick={() => setParticipantes([...participantes, { nome: "", detalhe: "" }])}>+ Participante</Button>
          </div>
        </div>
        <Notice msg={msg} />
        <div className="flex justify-end gap-2 pt-1">
          <Button type="button" variant="ghost" onClick={onClose}>Cancelar</Button>
          <Button type="submit" disabled={busy}>{initial ? "Salvar" : "Criar lembrete"}</Button>
        </div>
      </form>
    </Modal>
  );
}
