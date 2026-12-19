"use client";

import { useCallback, useEffect, useState } from "react";
import { api, fmt, type DefaultModel, type Effort, type ModelGroup, type NotifyRule, type NotifySettings, type PushDevice, type Session } from "@/lib/api";
import { applyTheme, getTheme, type Theme } from "@/lib/theme";
import { currentSubscription, deviceLabel, disablePush, enablePush, pushSupported } from "@/lib/push";
import { useShareContext } from "@/lib/workspace";
import { Badge, Button, Card, Field, Notice, Toggle, ViewHeader, inputCls, useAction } from "@/components/ui";
import { ChavesIA, DiagnosticoChat, MeuNome } from "./conta";
import { ModelControls, EFFORT_LABEL, adjustNote, effortsOf, nearestEffort } from "@/components/model-picker";
import { Cores } from "./aparencia";
import { TrocarSenhaForm } from "@/components/trocar-senha";

const EVENTS: { id: NotifyRule["event"]; label: string; desc: string }[] = [
  { id: "LEMBRETE", label: "Lembretes", desc: "Na hora do aviso de cada lembrete" },
  { id: "ALERTA", label: "Monitoramentos", desc: "Palavra-chave ou menção num grupo monitorado" },
  { id: "APROVACAO", label: "Aprovações", desc: "O agente pediu para executar algo sensível" },
  { id: "EVOLUCAO", label: "Evoluções", desc: "Fim de cada rodada de um pedido de evolução e a atualização da documentação do agente" },
  { id: "METRICAS", label: "Métricas", desc: "Anomalia detectada no sistema (só para o admin)" },
  { id: "NOTICIAS", label: "Notícias", desc: "Notícia que bateu com uma palavra-chave (só para o admin)" },
];
const CHANNELS: { id: NotifyRule["channel"]; label: string }[] = [
  { id: "WHATSAPP", label: "WhatsApp" },
  { id: "DISCORD", label: "Discord" },
  { id: "PUSH", label: "Push (PWA)" },
];

export function ConfigView() {
  const [models, setModels] = useState<ModelGroup[]>([]);
  const [current, setCurrent] = useState<DefaultModel | null>(null);
  const [modelNote, setModelNote] = useState<string | null>(null);
  const [notify, setNotify] = useState<NotifySettings | null>(null);
  const [devices, setDevices] = useState<PushDevice[]>([]);
  const [thisDevice, setThisDevice] = useState(false);
  const [sessions, setSessions] = useState<Session[]>([]);
  const [discord, setDiscord] = useState("");
  const [theme, setTheme] = useState<Theme>("system");
  const [canPush, setCanPush] = useState(false); // só no navegador: evita divergência com o HTML do servidor
  const { busy, msg, setMsg, run } = useAction();

  const load = useCallback(async () => {
    const [m, c, n, d, s] = await Promise.all([
      api<ModelGroup[]>("agent/models"), api<DefaultModel>("agent/defaults"), api<NotifySettings>("notifications"),
      api<PushDevice[]>("notifications/push/devices"), api<Session[]>("sessions"),
    ]);
    setModels(m); setCurrent(c); setNotify(n); setDevices(d); setSessions(s);
    setThisDevice(Boolean(await currentSubscription().catch(() => null)));
  }, []);

  useEffect(() => { setTheme(getTheme()); setCanPush(pushSupported()); load().catch((e: Error) => setMsg({ kind: "err", text: e.message })); }, [load, setMsg]);
  useShareContext("Configurações", current ? `Padrão para conversas novas: ${current.label}${current.effort ? ` · ${EFFORT_LABEL[current.effort]}` : ""}. Troca automática no limite: ${current.fallback ?? "desligada"}.` : "");

  function saveDefault(model: string, effort: Effort | null) {
    run(async () => setCurrent(await api<DefaultModel>("agent/defaults", { method: "PUT", body: JSON.stringify({ model, effort }) })), "Padrão salvo.");
  }

  const enabled = (e: string, c: string) => notify?.rules.find((r) => r.event === e && r.channel === c)?.enabled ?? false;
  const channelReady = (c: NotifyRule["channel"]) => c === "WHATSAPP" ? notify?.whatsappReady : c === "DISCORD" ? Boolean(notify?.discordHint) : (notify?.pushDevices ?? 0) > 0;

  return (
    <div className="@container space-y-4">
      <ViewHeader title="Configurações" />
      <Notice msg={msg} onClose={() => setMsg(null)} />

      <MeuNome />
      <Card title="Senha"><TrocarSenhaForm /></Card>
      <ChavesIA onChange={() => load().catch(() => {})} />
      <DiagnosticoChat />

      <Card title="Modelo">
        <div className="grid grid-cols-1 gap-3 @xl:grid-cols-[minmax(0,26rem)_1fr] @xl:items-start">
          {current && (
            <ModelControls groups={models} alias={current.alias} label={current.label} effort={current.effort} efforts={current.efforts} disabled={busy}
              onModel={(alias) => {
                // Ao trocar de modelo, o esforço cai para o nível aceito mais próximo (e o aviso aparece)
                const efforts = effortsOf(models, alias);
                const effort = nearestEffort(current.effort, efforts);
                setModelNote(adjustNote(current.effort, effort, efforts));
                saveDefault(alias, effort);
              }}
              onEffort={(effort: Effort) => { setModelNote(null); saveDefault(current.alias, effort); }} />
          )}
          <div className="space-y-1 text-xs text-muted">
            <p>Padrão usado em <b>toda conversa nova</b> (painel e WhatsApp). No chat, o seletor perto do campo de mensagem troca só a conversa aberta; no WhatsApp, use /definir-modelo e /definir-esforco.</p>
            <p>O histórico continua ao trocar de modelo. Troca automática no limite: <b>{current?.fallback ?? "desligada"}</b></p>
            {modelNote && <p className="text-warn">{modelNote}</p>}
          </div>
        </div>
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

        <div className="mt-5 grid grid-cols-1 gap-4 border-t border-line pt-4 @3xl:grid-cols-3">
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

      <div className="grid grid-cols-1 gap-4 @3xl:grid-cols-2">
        <Card title="Aparência">
          <div className="flex flex-wrap gap-2" role="radiogroup">
            {([["system", "Sistema"], ["light", "Claro"], ["dark", "Escuro"]] as const).map(([v, l]) => (
              <button key={v} role="radio" aria-checked={theme === v} onClick={() => { setTheme(v); applyTheme(v); }}
                className={`min-w-[5.5rem] flex-1 rounded-lg border px-3 py-2 text-sm ${theme === v ? "border-accent bg-accent-soft text-accent" : "border-line"}`}>{l}</button>
            ))}
          </div>
          <Cores theme={theme} />
        </Card>

        <Card title="Sessões abertas" actions={
          <Button size="sm" variant="danger" disabled={busy} onClick={() => confirm("Sair de todos os aparelhos, inclusive este?") && run(async () => { await api("sessions/revoke-all", { method: "POST" }); window.location.href = "/login"; })}>Sair de todos</Button>
        }>
          <ul className="space-y-1.5 text-xs">
            {sessions.map((s) => (
              <li key={s.id} className="flex min-w-0 flex-wrap items-center justify-between gap-x-2 gap-y-0.5">
                <span className="min-w-0 max-w-full flex-1 truncate text-muted">{s.userAgent ?? "Desconhecido"}</span>
                <span className="shrink-0 text-faint">{s.current ? <Badge tone="ok">esta</Badge> : `desde ${fmt(s.createdAt)}`}</span>
              </li>
            ))}
          </ul>
        </Card>
      </div>
    </div>
  );
}
