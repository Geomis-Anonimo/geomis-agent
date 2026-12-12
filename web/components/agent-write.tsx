"use client";

import { useCallback, useEffect, useState } from "react";
import { api, fmt, type Group, type ScheduledMessage, type Tool, type WriteTarget } from "@/lib/api";
import { Badge, Button, Notice, Toggle, inputCls, useAction } from "@/components/ui";

const SEND_TOOL = "geomis__enviar_mensagem_whatsapp";
const SCHEDULE_LABEL: Record<ScheduledMessage["status"], string> = { pending: "agendada", sent: "enviada", failed: "falhou", canceled: "cancelada" };

/**
 * Onde o agente pode escrever além do grupo dele. Lista vazia = só leitura em todas as outras conversas.
 * Com a conversa liberada, dá para pedir no grupo do agente: "às 15h manda 'X' no grupo Y".
 */
export function AgentWriteSection() {
  const [targets, setTargets] = useState<WriteTarget[]>([]);
  const [groups, setGroups] = useState<Group[]>([]);
  const [scheduled, setScheduled] = useState<ScheduledMessage[]>([]);
  const [askFirst, setAskFirst] = useState<boolean | null>(null);
  const [kind, setKind] = useState<"group" | "contact">("group");
  const [groupJid, setGroupJid] = useState("");
  const [number, setNumber] = useState("");
  const [label, setLabel] = useState("");
  const { busy, msg, setMsg, run } = useAction();

  const load = useCallback(async () => {
    const [t, s, tools] = await Promise.all([
      api<WriteTarget[]>("whatsapp/write-targets"), api<ScheduledMessage[]>("whatsapp/scheduled?limit=10"), api<Tool[]>("tools"),
    ]);
    setTargets(t);
    setScheduled(s);
    const send = tools.find((x) => x.key === SEND_TOOL);
    setAskFirst(send ? send.permission !== "allow" : null);
  }, []);

  useEffect(() => {
    load().catch((e: Error) => setMsg({ kind: "err", text: e.message }));
    api<Group[]>("whatsapp/groups").then(setGroups).catch(() => setGroups([])); // só com o WhatsApp conectado
  }, [load, setMsg]);

  const available = groups.filter((g) => !targets.some((t) => t.chatJid === g.jid)).sort((a, b) => a.name.localeCompare(b.name));

  function add(e: React.FormEvent) {
    e.preventDefault();
    const body = kind === "group" ? { isGroup: true, value: groupJid } : { isGroup: false, value: number, label };
    const name = kind === "group" ? groups.find((g) => g.jid === groupJid)?.name : label || number;
    if (!window.confirm(`Liberar o agente para escrever em "${name}"?`)) return;
    run(async () => {
      await api("whatsapp/write-targets", { method: "POST", body: JSON.stringify(body) });
      setGroupJid(""); setNumber(""); setLabel("");
      await load();
    }, `Escrita liberada em "${name}".`);
  }

  return (
    <section className="rounded-xl border border-line bg-panel p-5">
      <h2 className="text-lg font-semibold">Escrita do agente</h2>
      <Notice msg={msg} onClose={() => setMsg(null)} />
      <p className="mb-4 mt-1 text-sm text-muted">
        O agente sempre escreve no grupo dele. Nas outras conversas ele só <b>lê</b>, a não ser nas que você liberar aqui.
        Com a conversa liberada, você pode pedir no grupo do agente, por exemplo: &quot;às 15h manda &apos;finalizamos os testes&apos; no grupo X&quot;.
      </p>

      <p className="mb-1.5 text-xs font-medium text-muted">Conversas em que o agente pode escrever</p>
      {targets.length === 0 ? (
        <p className="mb-3 text-sm text-faint">Nenhuma: só leitura em todas as outras conversas.</p>
      ) : (
        <ul className="mb-3 flex flex-wrap gap-2">
          {targets.map((t) => (
            <li key={t.id} className="inline-flex items-center gap-1.5 rounded-full border border-line bg-raised px-3 py-1 text-sm">
              <span className="text-[10px] uppercase text-faint">{t.isGroup ? "grupo" : "contato"}</span>
              {t.chatName}
              <button className="text-faint hover:text-danger disabled:opacity-60" disabled={busy} aria-label={`Tirar escrita de ${t.chatName}`}
                onClick={() => run(async () => { await api(`whatsapp/write-targets/${t.id}`, { method: "DELETE" }); await load(); }, `"${t.chatName}" voltou para só leitura.`)}>×</button>
            </li>
          ))}
        </ul>
      )}

      <form onSubmit={add} className="flex flex-wrap items-end gap-2">
        <select value={kind} onChange={(e) => setKind(e.target.value as "group" | "contact")} className={`${inputCls} w-auto`} aria-label="Tipo">
          <option value="group">Grupo</option>
          <option value="contact">Contato</option>
        </select>
        {kind === "group" ? (
          <select value={groupJid} onChange={(e) => setGroupJid(e.target.value)} className={`${inputCls} min-w-56 flex-1`} aria-label="Grupo">
            <option value="">{groups.length ? "Escolha um grupo…" : "Conecte o WhatsApp para listar os grupos"}</option>
            {available.map((g) => <option key={g.jid} value={g.jid}>{g.name}</option>)}
          </select>
        ) : (
          <>
            <input type="tel" inputMode="tel" value={number} onChange={(e) => setNumber(e.target.value)} placeholder="+55 11 99999-8888" maxLength={30} className={`${inputCls} min-w-44 flex-1`} aria-label="Número" />
            <input value={label} onChange={(e) => setLabel(e.target.value)} placeholder="Nome (opcional)" maxLength={120} className={`${inputCls} min-w-36 flex-1`} aria-label="Nome do contato" />
          </>
        )}
        <Button type="submit" disabled={busy || (kind === "group" ? !groupJid : !number.trim())}>Liberar</Button>
      </form>

      <div className="mt-4 flex items-center justify-between gap-3 border-t border-line pt-4">
        <div>
          <p className="text-sm font-medium">Pedir minha aprovação antes de cada envio</p>
          <p className="text-xs text-muted">
            {askFirst === false ? "Desligado: o agente envia (ou agenda) direto quando você pedir." : "Ligado: cada envio espera /aprovar-acao ou a aprovação no painel (expira em 10 min)."}
          </p>
        </div>
        {askFirst !== null && (
          <Toggle checked={askFirst} disabled={busy} label="Pedir aprovação antes de cada envio"
            onChange={(v) => run(async () => {
              await api(`tools/${SEND_TOOL}/permission`, { method: "PUT", body: JSON.stringify({ permission: v ? "ask" : "allow" }) });
              setAskFirst(v);
            }, v ? "Cada envio vai pedir sua aprovação." : "O agente vai enviar sem pedir aprovação.")} />
        )}
      </div>

      <div className="mt-4 border-t border-line pt-4">
        <p className="mb-1.5 text-xs font-medium text-muted">Mensagens agendadas</p>
        {scheduled.length === 0 ? (
          <p className="text-sm text-faint">Nenhuma.</p>
        ) : (
          <ul className="space-y-1.5 text-sm">
            {scheduled.map((m) => (
              <li key={m.id} className="flex items-start justify-between gap-3">
                <div className="min-w-0">
                  <p className="truncate"><b>{m.chatName}</b> · <span className="text-muted">{fmt(m.sendAt)}</span>{" "}
                    <Badge tone={m.status === "pending" ? "accent" : m.status === "sent" ? "ok" : m.status === "failed" ? "danger" : "neutral"}>{SCHEDULE_LABEL[m.status]}</Badge>
                  </p>
                  <p className="truncate text-xs text-muted" title={m.text}>{m.text}</p>
                  {m.error && <p className="text-xs text-danger">{m.error}</p>}
                </div>
                {m.status === "pending" && (
                  <button className="shrink-0 text-xs text-faint hover:text-danger disabled:opacity-60" disabled={busy}
                    onClick={() => run(async () => { await api(`whatsapp/scheduled/${m.id}/cancel`, { method: "POST" }); await load(); }, "Agendamento cancelado.")}>cancelar</button>
                )}
              </li>
            ))}
          </ul>
        )}
      </div>
    </section>
  );
}
