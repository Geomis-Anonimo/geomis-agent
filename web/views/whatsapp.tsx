"use client";

import { useCallback, useEffect, useState } from "react";
import { api, fmt, STATE_LABEL, type Alert, type Group, type Rule, type Status } from "@/lib/api";
import { useShareContext } from "@/lib/workspace";
import { ViewHeader } from "@/components/ui";
import { AgentWriteSection } from "@/components/agent-write";

export function WhatsAppView() {
  const [status, setStatus] = useState<Status | null>(null);
  const [qr, setQr] = useState<string | null>(null);
  const [groups, setGroups] = useState<Group[]>([]);
  const [rules, setRules] = useState<Rule[]>([]);
  const [alerts, setAlerts] = useState<Alert[]>([]);
  const [msg, setMsg] = useState<{ kind: "ok" | "err"; text: string } | null>(null);
  const [busy, setBusy] = useState(false);
  const [mentions, setMentions] = useState<string[]>([]);
  const [newNumber, setNewNumber] = useState("");

  const connected = status?.state === "open";

  useShareContext(
    "WhatsApp",
    `Conexão: ${status ? STATE_LABEL[status.state] ?? status.state : "?"}; grupo do agente: ${status?.agentGroupName ?? "não definido"}.\n`
      + `Monitoramentos:\n${rules.map((r) => `#${r.id} ${r.chatName} (${r.keywords.join(", ") || "sem palavras"})`).join("\n") || "nenhum"}\n`
      + `Avisos recentes:\n${alerts.slice(0, 10).map((a) => `${fmt(a.createdAt)} ${a.chatName} · ${a.sender}: ${a.excerpt}`).join("\n") || "nenhum"}`,
  );

  const loadStatus = useCallback(async () => {
    const s = await api<Status>("whatsapp/status");
    setStatus(s);
    if (s.state === "open") setQr(null);
  }, []);

  // Cada bloco aparece assim que a sua parte responde, sem esperar a mais lenta
  const refresh = useCallback(async () => {
    const results = await Promise.allSettled([
      loadStatus(),
      api<Rule[]>("monitor-rules").then(setRules),
      api<Alert[]>("alerts?limit=20").then(setAlerts),
      api<{ numbers: string[] }>("whatsapp/mention-numbers").then((m) => setMentions(m.numbers)),
    ]);
    const failed = results.find((r): r is PromiseRejectedResult => r.status === "rejected");
    if (failed) throw failed.reason;
  }, [loadStatus]);

  useEffect(() => {
    refresh().catch((e: Error) => setMsg({ kind: "err", text: e.message }));
  }, [refresh]);

  // Grupos: uma busca só por tela (vem do banco do Geomis), usada também em "Escrita do agente"
  useEffect(() => {
    if (!connected) return;
    api<Group[]>("whatsapp/groups").then(setGroups).catch(() => setGroups([]));
  }, [connected]);

  // Enquanto o QR estiver na tela, confere só o status a cada 3s
  useEffect(() => {
    if (!qr) return;
    const t = setInterval(() => loadStatus().catch(() => {}), 3000);
    return () => clearInterval(t);
  }, [qr, loadStatus]);

  async function run(action: () => Promise<void>, okText?: string) {
    setBusy(true);
    setMsg(null);
    try {
      await action();
      if (okText) setMsg({ kind: "ok", text: okText });
      await refresh();
    } catch (e) {
      setMsg({ kind: "err", text: (e as Error).message });
    } finally {
      setBusy(false);
    }
  }

  async function saveMentions(numbers: string[]) {
    await api("whatsapp/mention-numbers", { method: "PUT", body: JSON.stringify({ numbers }) });
  }

  return (
    <div className="space-y-6">
      <ViewHeader title="WhatsApp" subtitle="Conexão por QR Code, grupo do agente, menções, escrita do agente e monitoramentos" />

      {msg && (
        <p className={`whitespace-pre-line rounded-lg px-4 py-3 text-sm ${msg.kind === "ok" ? "bg-accent-soft text-accent" : "bg-[color-mix(in_srgb,var(--color-danger)_12%,transparent)] text-danger"}`}>
          {msg.text}
        </p>
      )}

      {/* Conexão */}
      <section className="rounded-xl border border-line bg-panel p-5">
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div>
            <h2 className="text-lg font-semibold">Conexão</h2>
            <p className="mt-1 flex items-center gap-2 text-sm text-muted">
              <span className={`h-2 w-2 rounded-full ${connected ? "bg-accent" : "bg-amber-500"}`} />
              {status ? STATE_LABEL[status.state] ?? status.state : "Carregando…"}
            </p>
          </div>
          {status && !status.available && !connected ? (
            <p className="max-w-sm text-sm text-muted">
              A conexão de WhatsApp para usuários está desligada pelo administrador. Use o agente pelo chat do painel.
            </p>
          ) : connected ? (
            <button
              disabled={busy}
              onClick={() => run(() => api("whatsapp/logout", { method: "POST" }), "WhatsApp desconectado.")}
              className="rounded-lg border border-line px-4 py-2 text-sm hover:border-danger hover:text-danger disabled:opacity-60"
            >
              Desconectar
            </button>
          ) : (
            <button
              disabled={busy}
              onClick={() =>
                run(async () => {
                  const res = await api<{ base64: string | null; pairingCode: string | null }>("whatsapp/connect", { method: "POST" });
                  setQr(res.base64);
                })
              }
              className="rounded-lg bg-accent px-4 py-2 text-sm font-medium text-accent-ink hover:opacity-90 disabled:opacity-60"
            >
              {qr ? "Gerar novo QR Code" : "Conectar WhatsApp"}
            </button>
          )}
        </div>

        {qr && !connected && (
          <div className="mt-6 flex flex-col items-center gap-3 border-t border-line pt-6 sm:flex-row sm:items-start sm:gap-8">
            {/* eslint-disable-next-line @next/next/no-img-element */}
            <img src={qr} alt="QR Code do WhatsApp" className="h-56 w-56 rounded-lg border border-line" />
            <ol className="list-decimal space-y-1 pl-5 text-sm text-muted">
              <li>Abra o WhatsApp no celular.</li>
              <li>Vá em <b>Aparelhos conectados</b> → <b>Conectar um aparelho</b>.</li>
              <li>Aponte a câmera para o QR Code. Esta tela atualiza sozinha.</li>
            </ol>
          </div>
        )}
      </section>

      {/* Grupo do agente */}
      <section className="rounded-xl border border-line bg-panel p-5">
        <h2 className="text-lg font-semibold">Grupo do agente</h2>
        <p className="mt-1 text-sm text-muted">
          Crie um grupo só com você. É por ele que você conversa com o Geomis. Você também pode enviar{" "}
          <code className="rounded bg-ground px-1 font-mono">/definir-grupo-agente</code> dentro do grupo.
        </p>
        <p className="mt-4 text-sm">
          Atual: <b>{status?.agentGroupName ?? "não definido"}</b>
        </p>
        {status?.agentGroupShared && (
          <p className="mt-3 rounded-lg bg-[color-mix(in_srgb,var(--color-danger)_12%,transparent)] px-3 py-2 text-sm text-danger">
            Esse grupo tem outras pessoas. Por segurança, o agente não lê nem responde nele. Crie um grupo só com você e
            defina ele aqui (ou envie <code className="font-mono">/definir-grupo-agente</code> dentro dele).
          </p>
        )}
        {connected && groups.length > 0 && (
          <AgentGroupPicker
            groups={groups}
            current={status?.agentGroupJid ?? ""}
            busy={busy}
            onSave={(g) =>
              run(
                () => api("whatsapp/agent-group", { method: "PUT", body: JSON.stringify({ jid: g.jid, name: g.name }) }),
                `"${g.name}" agora é o grupo do agente.`,
              )
            }
          />
        )}
      </section>

      {/* Menções */}
      <section className="rounded-xl border border-line bg-panel p-5">
        <h2 className="text-lg font-semibold">Menções</h2>
        <p className="mt-1 text-sm text-muted">
          Nos monitoramentos com &quot;Avisar quando me mencionarem&quot;, você recebe aviso quando alguém marcar um destes números:
          o seu e, se quiser, outros (até 10). Use DDI + DDD + número; no Brasil, vale com ou sem o 9.
        </p>
        {mentions.length === 0 ? (
          <p className="mt-4 text-sm text-warn">Nenhum número cadastrado: o aviso de menção está desligado.</p>
        ) : (
          <ul className="mt-4 flex flex-wrap gap-2">
            {mentions.map((n) => (
              <li key={n} className="inline-flex items-center gap-1.5 rounded-full border border-line bg-raised px-3 py-1 text-sm">
                <span className="tabular-nums">+{n}</span>
                <button
                  disabled={busy}
                  aria-label={`Remover +${n}`}
                  onClick={() => run(() => saveMentions(mentions.filter((x) => x !== n)), "Número removido.")}
                  className="text-faint hover:text-danger disabled:opacity-60"
                >
                  ×
                </button>
              </li>
            ))}
          </ul>
        )}
        <form
          className="mt-4 flex max-w-md flex-wrap gap-3"
          onSubmit={(e) => {
            e.preventDefault();
            const v = newNumber.trim();
            if (v) run(async () => { await saveMentions([...mentions, v]); setNewNumber(""); }, "Número salvo.");
          }}
        >
          <input
            type="tel"
            inputMode="tel"
            autoComplete="tel"
            maxLength={30}
            value={newNumber}
            onChange={(e) => setNewNumber(e.target.value)}
            placeholder="+55 11 99999-8888"
            aria-label="Novo número"
            className="min-w-0 flex-1 rounded-lg border border-line bg-ground px-3 py-2 text-base outline-none focus:border-accent sm:text-sm"
          />
          <button
            type="submit"
            disabled={busy || !newNumber.trim() || mentions.length >= 10}
            className="rounded-lg bg-accent px-4 py-2 text-sm font-medium text-accent-ink hover:opacity-90 disabled:opacity-50"
          >
            Adicionar
          </button>
        </form>
      </section>

      {/* Escrita do agente fora do grupo dele */}
      <AgentWriteSection groups={groups} />

      {/* Monitoramentos */}
      <section className="space-y-4">
        <h2 className="text-lg font-semibold">Monitoramentos</h2>
        <RuleForm
          busy={busy}
          onCreate={(payload) =>
            run(() => api("monitor-rules", { method: "POST", body: JSON.stringify(payload) }), "Monitoramento salvo.")
          }
        />
        {rules.length === 0 ? (
          <p className="text-sm text-muted">Nenhum monitoramento ativo.</p>
        ) : (
          <ul className="divide-y divide-line overflow-hidden rounded-2xl border border-line bg-panel">
            {rules.map((r) => (
              <li key={r.id} className="flex items-center justify-between gap-4 px-5 py-4">
                <div>
                  <p className="font-medium">
                    <span className="mr-2 font-mono text-xs text-muted">#{r.id}</span>
                    {r.chatName}
                    <span className="ml-2 rounded bg-ground px-1.5 py-0.5 text-xs text-muted">{r.isGroup ? "grupo" : "contato"}</span>
                  </p>
                  <p className="mt-1 text-sm text-muted">
                    {r.keywords.length ? r.keywords.join(", ") : "sem palavras-chave"} · menções: {r.notifyMention ? "sim" : "não"}
                  </p>
                </div>
                <button
                  disabled={busy}
                  onClick={() => run(() => api(`monitor-rules/${r.id}`, { method: "DELETE" }), `Monitoramento #${r.id} removido.`)}
                  className="text-sm text-muted hover:text-danger disabled:opacity-60"
                >
                  Remover
                </button>
              </li>
            ))}
          </ul>
        )}
      </section>

      {/* Avisos */}
      <section className="space-y-3">
        <h2 className="text-lg font-semibold">Avisos recentes</h2>
        {alerts.length === 0 ? (
          <p className="text-sm text-muted">Nenhum aviso ainda.</p>
        ) : (
          <ul className="divide-y divide-line overflow-hidden rounded-xl border border-line bg-panel">
            {alerts.map((a) => (
              <li key={a.id} className="px-4 py-3 text-sm">
                <p className="flex flex-wrap items-center gap-2">
                  <b>{a.chatName}</b>
                  <span className="text-xs text-faint">{fmt(a.createdAt)} · {a.reason}</span>
                </p>
                <p className="mt-1 text-muted"><span className="text-ink">{a.sender}:</span> {a.excerpt}</p>
              </li>
            ))}
          </ul>
        )}
      </section>
    </div>
  );
}

function AgentGroupPicker({
  groups, current, busy, onSave,
}: { groups: Group[]; current: string; busy: boolean; onSave: (g: Group) => void }) {
  const [jid, setJid] = useState(current);
  const selected = groups.find((g) => g.jid === jid);
  return (
    <div className="mt-4 flex flex-wrap gap-3">
      <select
        value={jid}
        onChange={(e) => setJid(e.target.value)}
        className="min-w-64 rounded-lg border border-line bg-ground px-3 py-2 text-sm"
      >
        <option value="">Escolha um grupo…</option>
        {groups.map((g) => (
          <option key={g.jid} value={g.jid}>{g.name}</option>
        ))}
      </select>
      <button
        disabled={busy || !selected || jid === current}
        onClick={() => selected && onSave(selected)}
        className="rounded-lg bg-accent px-4 py-2 text-sm font-medium text-accent-ink hover:opacity-90 disabled:opacity-50"
      >
        Salvar
      </button>
    </div>
  );
}

type RulePayload = { isGroup: boolean; target: string; keywords: string[]; notifyMention: boolean };

function RuleForm({ busy, onCreate }: { busy: boolean; onCreate: (p: RulePayload) => void }) {
  const [isGroup, setIsGroup] = useState(true);
  const [target, setTarget] = useState("");
  const [keywords, setKeywords] = useState("");
  const [notifyMention, setNotifyMention] = useState(true);

  function submit(e: React.FormEvent) {
    e.preventDefault();
    onCreate({
      isGroup,
      target: target.trim(),
      keywords: keywords.split(",").map((k) => k.trim()).filter(Boolean),
      notifyMention,
    });
  }

  const input = "mt-1 w-full rounded-lg border border-line bg-ground px-3 py-2 text-sm outline-none focus:border-accent";

  return (
    <form onSubmit={submit} className="grid gap-4 rounded-xl border border-line bg-panel p-5 sm:grid-cols-2">
      <label className="block">
        <span className="text-sm text-muted">Tipo</span>
        <select value={isGroup ? "g" : "c"} onChange={(e) => setIsGroup(e.target.value === "g")} className={input}>
          <option value="g">Grupo</option>
          <option value="c">Contato</option>
        </select>
      </label>
      <label className="block">
        <span className="text-sm text-muted">{isGroup ? "Nome do grupo" : "Número com DDI e DDD"}</span>
        <input
          required
          maxLength={120}
          value={target}
          onChange={(e) => setTarget(e.target.value)}
          placeholder={isGroup ? "Time Backend" : "5511999999999"}
          className={input}
        />
      </label>
      <label className="block sm:col-span-2">
        <span className="text-sm text-muted">Palavras-chave (separe por vírgula)</span>
        <input
          maxLength={500}
          value={keywords}
          onChange={(e) => setKeywords(e.target.value)}
          placeholder="deploy, produção, urgente"
          className={input}
        />
      </label>
      <label className="flex items-center gap-2 text-sm">
        <input type="checkbox" checked={notifyMention} onChange={(e) => setNotifyMention(e.target.checked)} className="accent-[var(--color-accent)]" />
        Avisar quando me mencionarem
      </label>
      <div className="sm:text-right">
        <button
          type="submit"
          disabled={busy}
          className="rounded-lg bg-accent px-4 py-2 text-sm font-medium text-accent-ink hover:opacity-90 disabled:opacity-60"
        >
          Adicionar monitoramento
        </button>
      </div>
    </form>
  );
}
