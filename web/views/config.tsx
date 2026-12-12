"use client";

import { useCallback, useEffect, useState } from "react";
import { api, fmt, type CurrentModel, type ModelOption, type NotifyRule, type NotifySettings, type PushDevice, type Session } from "@/lib/api";
import { applyTheme, getTheme, type Theme } from "@/lib/theme";
import { currentSubscription, deviceLabel, disablePush, enablePush, pushSupported } from "@/lib/push";
import { useShareContext } from "@/lib/workspace";
import { Badge, Button, Card, Field, Notice, Toggle, ViewHeader, inputCls, useAction } from "@/components/ui";

const EVENTS: { id: NotifyRule["event"]; label: string; desc: string }[] = [
  { id: "LEMBRETE", label: "Lembretes", desc: "Na hora do aviso de cada lembrete" },
  { id: "ALERTA", label: "Monitoramentos", desc: "Palavra-chave ou menção num grupo monitorado" },
  { id: "APROVACAO", label: "Aprovações", desc: "O agente pediu para executar algo sensível" },
];
const CHANNELS: { id: NotifyRule["channel"]; label: string }[] = [
  { id: "WHATSAPP", label: "WhatsApp" },
  { id: "DISCORD", label: "Discord" },
  { id: "PUSH", label: "Push (PWA)" },
];

export function ConfigView() {
  const [models, setModels] = useState<ModelOption[]>([]);
  const [current, setCurrent] = useState<CurrentModel | null>(null);
  const [notify, setNotify] = useState<NotifySettings | null>(null);
  const [mentions, setMentions] = useState<string[]>([]);
  const [newNumber, setNewNumber] = useState("");
  const [devices, setDevices] = useState<PushDevice[]>([]);
  const [thisDevice, setThisDevice] = useState(false);
  const [sessions, setSessions] = useState<Session[]>([]);
  const [discord, setDiscord] = useState("");
  const [theme, setTheme] = useState<Theme>("system");
  const [canPush, setCanPush] = useState(false); // só no navegador: evita divergência com o HTML do servidor
  const { busy, msg, setMsg, run } = useAction();

  const load = useCallback(async () => {
    const [m, c, n, d, s] = await Promise.all([
      api<ModelOption[]>("agent/models"), api<CurrentModel>("agent/model"), api<NotifySettings>("notifications"),
      api<PushDevice[]>("notifications/push/devices"), api<Session[]>("sessions"),
    ]);
    setModels(m); setCurrent(c); setNotify(n); setDevices(d); setSessions(s);
    setMentions((await api<{ numbers: string[] }>("whatsapp/mention-numbers")).numbers);
    setThisDevice(Boolean(await currentSubscription().catch(() => null)));
  }, []);

  useEffect(() => { setTheme(getTheme()); setCanPush(pushSupported()); load().catch((e: Error) => setMsg({ kind: "err", text: e.message })); }, [load, setMsg]);
  useShareContext("Configurações", current ? `Modelo do chat do painel: ${current.alias}. Troca automática no limite: ${current.fallback ?? "desligada"}.` : "");

  async function saveMentions(numbers: string[]) {
    setMentions((await api<{ numbers: string[] }>("whatsapp/mention-numbers", { method: "PUT", body: JSON.stringify({ numbers }) })).numbers);
  }

  const enabled = (e: string, c: string) => notify?.rules.find((r) => r.event === e && r.channel === c)?.enabled ?? false;
  const channelReady = (c: NotifyRule["channel"]) => c === "WHATSAPP" ? notify?.whatsappReady : c === "DISCORD" ? Boolean(notify?.discordHint) : (notify?.pushDevices ?? 0) > 0;

  return (
    <div className="@container space-y-4">
      <ViewHeader title="Configurações" />
      <Notice msg={msg} onClose={() => setMsg(null)} />

      <Card title="Modelo do agente">
        <div className="grid gap-3 @xl:grid-cols-[1fr_auto] sm:items-end">
          <Field label="Modelo do chat do painel" hint="No WhatsApp, use /definir-modelo. O histórico continua ao trocar de modelo.">
            <select value={current?.alias ?? ""} className={inputCls} disabled={busy}
              onChange={(e) => run(async () => setCurrent(await api<CurrentModel>("agent/model", { method: "PUT", body: JSON.stringify({ model: e.target.value }) })), "Modelo trocado.")}>
              {models.map((m) => <option key={m.alias} value={m.alias}>{m.label}</option>)}
            </select>
          </Field>
          <p className="text-xs text-muted">Troca automática no limite: <b>{current?.fallback ?? "desligada"}</b></p>
        </div>
      </Card>

      <Card title="Menções no WhatsApp">
        <p className="mb-3 text-xs text-muted">
          Nos monitoramentos com &quot;Avisar quando me mencionarem&quot;, você recebe alerta quando alguém marcar um destes números.
          Use DDI + DDD + número (ex.: 5511999998888). No Brasil, vale com ou sem o 9.
        </p>
        {mentions.length === 0 ? (
          <p className="mb-3 text-xs text-warn">Nenhum número cadastrado: o alerta de menção está desligado.</p>
        ) : (
          <ul className="mb-3 flex flex-wrap gap-2">
            {mentions.map((n) => (
              <li key={n} className="inline-flex items-center gap-1.5 rounded-full border border-line bg-raised px-2.5 py-1 text-sm">
                <span className="tabular-nums">+{n}</span>
                <button className="text-faint hover:text-danger" disabled={busy} aria-label={`Remover +${n}`}
                  onClick={() => run(() => saveMentions(mentions.filter((x) => x !== n)), "Número removido.")}>×</button>
              </li>
            ))}
          </ul>
        )}
        <form className="flex max-w-md gap-2"
          onSubmit={(e) => { e.preventDefault(); const v = newNumber.trim(); if (!v) return; run(async () => { await saveMentions([...mentions, v]); setNewNumber(""); }, "Número salvo."); }}>
          <input type="tel" inputMode="tel" value={newNumber} onChange={(e) => setNewNumber(e.target.value)} placeholder="+55 11 99999-8888"
            maxLength={30} autoComplete="tel" className={inputCls} aria-label="Novo número" />
          <Button type="submit" disabled={busy || !newNumber.trim() || mentions.length >= 10}>Adicionar</Button>
        </form>
      </Card>

      <Card title="Notificações">
        <div className="overflow-x-auto">
          <table className="w-full text-sm">
            <thead>
              <tr className="text-left text-xs text-muted">
                <th className="py-2 pr-3 font-medium">Evento</th>
                {CHANNELS.map((c) => (
                  <th key={c.id} className="px-3 py-2 text-center font-medium">
                    {c.label}
                    {!channelReady(c.id) && <span className="block text-[10px] font-normal text-warn">não configurado</span>}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody className="divide-y divide-line">
              {EVENTS.map((e) => (
                <tr key={e.id}>
                  <td className="py-2.5 pr-3"><span className="block font-medium">{e.label}</span><span className="text-xs text-faint">{e.desc}</span></td>
                  {CHANNELS.map((c) => (
                    <td key={c.id} className="px-3 py-2.5 text-center">
                      <span className="inline-flex"><Toggle checked={enabled(e.id, c.id)} disabled={busy} label={`${e.label} por ${c.label}`}
                        onChange={(v) => run(async () => setNotify(await api<NotifySettings>("notifications/rules", { method: "PUT", body: JSON.stringify({ event: e.id, channel: c.id, enabled: v }) })))} /></span>
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>

        <div className="mt-5 grid gap-4 border-t border-line pt-4 @3xl:grid-cols-3">
          <div>
            <p className="mb-1 text-sm font-medium">WhatsApp</p>
            <p className="text-xs text-muted">{notify?.whatsappReady ? "Avisos vão para o grupo do agente." : "Defina o grupo do agente na tela WhatsApp."}</p>
            <Button size="sm" variant="outline" className="mt-2" disabled={busy || !notify?.whatsappReady}
              onClick={() => run(async () => { const r = await api<{ ok: boolean }>("notifications/test", { method: "POST", body: JSON.stringify({ channel: "WHATSAPP" }) }); if (!r.ok) throw new Error("Falhou."); }, "Teste enviado no WhatsApp.")}>Testar</Button>
          </div>
          <div>
            <p className="mb-1 text-sm font-medium">Discord {notify?.discordHint && <Badge tone="ok">{notify.discordHint}</Badge>}</p>
            <form className="flex gap-2" onSubmit={(e) => { e.preventDefault(); run(async () => { setNotify(await api<NotifySettings>("notifications/discord", { method: "PUT", body: JSON.stringify({ url: discord }) })); setDiscord(""); }, discord ? "Webhook salvo (criptografado)." : "Webhook removido."); }}>
              <input type="password" value={discord} onChange={(e) => setDiscord(e.target.value)} placeholder="https://discord.com/api/webhooks/…" maxLength={300} autoComplete="off" className={`${inputCls} text-xs`} />
              <Button size="sm" type="submit" disabled={busy || (!discord && !notify?.discordHint)}>{discord || !notify?.discordHint ? "Salvar" : "Remover"}</Button>
            </form>
            <Button size="sm" variant="outline" className="mt-2" disabled={busy || !notify?.discordHint}
              onClick={() => run(async () => { const r = await api<{ ok: boolean }>("notifications/test", { method: "POST", body: JSON.stringify({ channel: "DISCORD" }) }); if (!r.ok) throw new Error("O Discord não confirmou."); }, "Teste enviado no Discord.")}>Testar</Button>
          </div>
          <div>
            <p className="mb-1 text-sm font-medium">Push neste aparelho {thisDevice && <Badge tone="ok">ativo</Badge>}</p>
            <p className="text-xs text-muted">{canPush ? "Avisos do sistema mesmo com o painel fechado." : "Este navegador não suporta push. No iPhone, adicione o Geomis à tela inicial."}</p>
            <div className="mt-2 flex gap-2">
              {thisDevice ? (
                <Button size="sm" variant="danger" disabled={busy} onClick={() => run(async () => { await disablePush(); await load(); }, "Push desativado neste aparelho.")}>Desativar</Button>
              ) : (
                <Button size="sm" disabled={busy || !canPush} onClick={() => run(async () => { await enablePush(deviceLabel()); await load(); }, "Push ativado neste aparelho.")}>Ativar</Button>
              )}
              <Button size="sm" variant="outline" disabled={busy || devices.length === 0}
                onClick={() => run(async () => { const r = await api<{ ok: boolean }>("notifications/test", { method: "POST", body: JSON.stringify({ channel: "PUSH" }) }); if (!r.ok) throw new Error("Nenhum aparelho confirmou."); }, "Push de teste enviado.")}>Testar</Button>
            </div>
            {devices.length > 0 && (
              <ul className="mt-2 space-y-1 text-xs">
                {devices.map((d) => (
                  <li key={d.id} className="flex items-center justify-between gap-2 text-muted">
                    <span className="truncate">{d.label ?? d.service} · {fmt(d.createdAt)}</span>
                    <button className="text-faint hover:text-danger" onClick={() => run(async () => { await api(`notifications/push/devices/${d.id}`, { method: "DELETE" }); await load(); })}>remover</button>
                  </li>
                ))}
              </ul>
            )}
          </div>
        </div>
      </Card>

      <div className="grid gap-4 @3xl:grid-cols-2">
        <Card title="Aparência">
          <div className="flex gap-2" role="radiogroup">
            {([["system", "Sistema"], ["light", "Claro"], ["dark", "Escuro"]] as const).map(([v, l]) => (
              <button key={v} role="radio" aria-checked={theme === v} onClick={() => { setTheme(v); applyTheme(v); }}
                className={`flex-1 rounded-lg border px-3 py-2 text-sm ${theme === v ? "border-accent bg-accent-soft text-accent" : "border-line"}`}>{l}</button>
            ))}
          </div>
        </Card>

        <Card title="Sessões abertas" actions={
          <Button size="sm" variant="danger" disabled={busy} onClick={() => confirm("Sair de todos os aparelhos, inclusive este?") && run(async () => { await api("sessions/revoke-all", { method: "POST" }); window.location.href = "/login"; })}>Sair de todos</Button>
        }>
          <ul className="space-y-1.5 text-xs">
            {sessions.map((s) => (
              <li key={s.id} className="flex items-center justify-between gap-2">
                <span className="truncate text-muted">{s.userAgent ?? "Desconhecido"}</span>
                <span className="shrink-0 text-faint">{s.current ? <Badge tone="ok">esta</Badge> : `desde ${fmt(s.createdAt)}`}</span>
              </li>
            ))}
          </ul>
        </Card>
      </div>
    </div>
  );
}
