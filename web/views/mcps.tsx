"use client";

import { useCallback, useEffect, useMemo, useState } from "react";
import { api, fmt, type Approval, type McpServer, type Permission, type Tool, type ToolEvent } from "@/lib/api";
import { useShareContext } from "@/lib/workspace";
import { Badge, Button, Card, Empty, Field, Modal, Notice, Toggle, ViewHeader, inputCls, useAction } from "@/components/ui";
import { Icon } from "@/components/icons";

const PERM: { v: Permission; label: string }[] = [
  { v: "allow", label: "Liberada" },
  { v: "ask", label: "Perguntar antes" },
  { v: "deny", label: "Bloqueada" },
];

const STATUS_TONE: Record<string, "ok" | "danger" | "warn" | "neutral" | "accent"> = {
  ok: "ok", approved: "ok", error: "danger", blocked: "danger", denied: "danger", pending: "warn", expired: "neutral",
};

export function McpsView() {
  const [servers, setServers] = useState<McpServer[]>([]);
  const [tools, setTools] = useState<Tool[]>([]);
  const [approvals, setApprovals] = useState<Approval[]>([]);
  const [events, setEvents] = useState<ToolEvent[]>([]);
  const [tab, setTab] = useState<"servidores" | "ferramentas" | "aprovacoes" | "registro">("servidores");
  const [adding, setAdding] = useState(false);
  const [filter, setFilter] = useState("");
  const { busy, msg, setMsg, run } = useAction();

  const load = useCallback(async () => {
    const [s, t, a, e] = await Promise.all([
      api<McpServer[]>("mcp/servers"), api<Tool[]>("tools"), api<Approval[]>("approvals?limit=30"), api<ToolEvent[]>("tools/events?limit=80"),
    ]);
    setServers(s); setTools(t); setApprovals(a); setEvents(e);
  }, []);
  useEffect(() => { load().catch((e: Error) => setMsg({ kind: "err", text: e.message })); }, [load, setMsg]);

  // aprovações pendentes: atualiza a cada 10 s
  const pending = approvals.filter((a) => a.status === "pending");
  useEffect(() => {
    const t = setInterval(() => api<Approval[]>("approvals?limit=30").then(setApprovals).catch(() => {}), 10_000);
    return () => clearInterval(t);
  }, []);

  useShareContext(
    "MCPs e ferramentas",
    `Servidores MCP: ${servers.map((s) => `${s.name} (${s.slug}, ${s.status}, ${s.toolCount} ferramentas)`).join("; ") || "nenhum"}.\n`
      + `Aprovações pendentes: ${pending.map((a) => `#${a.id} ${a.toolKey}`).join(", ") || "nenhuma"}.`,
  );

  const grouped = useMemo(() => {
    const groups = new Map<string, Tool[]>();
    for (const t of tools) {
      if (filter && !t.key.toLowerCase().includes(filter.toLowerCase())) continue;
      const name = t.serverId == null ? "Skills do Geomis" : servers.find((s) => s.id === t.serverId)?.name ?? "MCP";
      groups.set(name, [...(groups.get(name) ?? []), t]);
    }
    return [...groups.entries()];
  }, [tools, servers, filter]);

  async function setPermission(key: string, permission: Permission) {
    await run(async () => {
      const t = await api<Tool>(`tools/${key}/permission`, { method: "PUT", body: JSON.stringify({ permission }) });
      setTools((list) => list.map((x) => (x.key === t.key ? { ...x, permission: t.permission } : x)));
    });
  }

  async function decide(id: number, action: "approve" | "deny") {
    await run(async () => {
      const r = await api<{ message: string }>(`approvals/${id}/${action}`, { method: "POST" });
      setMsg({ kind: "ok", text: r.message });
      await load();
    });
  }

  const tabs = [
    { id: "servidores", label: "Servidores" },
    { id: "ferramentas", label: "Ferramentas" },
    { id: "aprovacoes", label: `Aprovações${pending.length ? ` (${pending.length})` : ""}` },
    { id: "registro", label: "Registro" },
  ] as const;

  return (
    <div className="@container">
      <ViewHeader
        title="MCPs e ferramentas"
        subtitle="O agente escolhe a ferramenta sozinho. Você decide o que ele pode fazer sem perguntar."
        actions={<Button size="sm" onClick={() => setAdding(true)}><Icon name="plus" className="h-3.5 w-3.5" /> Adicionar MCP</Button>}
      />
      <div className="mb-3 flex gap-1 overflow-x-auto border-b border-line" role="tablist">
        {tabs.map((t) => (
          <button key={t.id} role="tab" aria-selected={tab === t.id} onClick={() => setTab(t.id)}
            className={`-mb-px whitespace-nowrap border-b-2 px-3 py-2 text-sm ${tab === t.id ? "border-accent font-medium text-accent" : "border-transparent text-muted hover:text-ink"}`}>
            {t.label}
          </button>
        ))}
      </div>
      <div className="mb-3"><Notice msg={msg} onClose={() => setMsg(null)} /></div>

      {tab === "servidores" && (
        servers.length === 0 ? <Empty>Nenhum MCP. As skills do Geomis já funcionam; adicione um MCP (ex.: Doop) para dar mais ferramentas ao agente.</Empty> : (
          <div className="grid gap-3 @4xl:grid-cols-2">
            {servers.map((s) => (
              <Card key={s.id} title={<span className="flex items-center gap-2">{s.name} <Badge tone={s.status === "ok" ? "ok" : "danger"}>{s.status === "ok" ? "conectado" : "erro"}</Badge></span>}
                actions={<>
                  <Button size="sm" variant="ghost" disabled={busy} onClick={() => run(async () => { await api(`mcp/servers/${s.id}/refresh`, { method: "POST" }); await load(); }, "Ferramentas atualizadas.")}><Icon name="refresh" className="h-3.5 w-3.5" /></Button>
                  <Button size="sm" variant="ghost" disabled={busy} onClick={() => confirm(`Remover o MCP ${s.name}? As permissões das ferramentas dele somem junto.`) && run(async () => { await api(`mcp/servers/${s.id}`, { method: "DELETE" }); await load(); }, "MCP removido.")}><Icon name="trash" className="h-3.5 w-3.5" /></Button>
                </>}>
                <dl className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-1 text-xs">
                  <dt className="text-faint">Endereço</dt><dd className="truncate font-mono">{s.url}</dd>
                  <dt className="text-faint">Prefixo</dt><dd className="font-mono">{s.slug}__</dd>
                  <dt className="text-faint">Credencial</dt>
                  <dd className="flex items-center gap-2">
                    {s.authType === "none" ? "nenhuma" : <><span className="font-mono">{s.credentialHint}</span><span className="text-faint">({s.authType === "bearer" ? "Bearer" : s.authHeader})</span>
                      <button className="text-accent hover:underline" onClick={() => { const c = prompt("Nova credencial (fica criptografada; nunca é mostrada de novo):"); if (c) run(async () => { await api(`mcp/servers/${s.id}/credential`, { method: "PUT", body: JSON.stringify({ credential: c }) }); await load(); }, "Credencial trocada."); }}>trocar</button></>}
                  </dd>
                  <dt className="text-faint">Ferramentas</dt><dd>{s.toolCount}</dd>
                  <dt className="text-faint">Último uso</dt><dd>{fmt(s.lastUsedAt)}</dd>
                </dl>
                {s.lastError && <p className="mt-2 text-xs text-danger">{s.lastError}</p>}
                <div className="mt-3 flex flex-wrap gap-4 border-t border-line pt-3 text-xs">
                  <span className="text-faint">Ativo em:</span>
                  {([["enabledWeb", "Chat do painel"], ["enabledWhatsapp", "WhatsApp"]] as const).map(([k, label]) => (
                    <label key={k} className="flex items-center gap-2">
                      <Toggle checked={s[k]} disabled={busy} label={label}
                        onChange={(v) => run(async () => { await api(`mcp/servers/${s.id}/scope`, { method: "PUT", body: JSON.stringify({ enabledWeb: k === "enabledWeb" ? v : s.enabledWeb, enabledWhatsapp: k === "enabledWhatsapp" ? v : s.enabledWhatsapp }) }); await load(); })} />
                      {label}
                    </label>
                  ))}
                </div>
              </Card>
            ))}
          </div>
        )
      )}

      {tab === "ferramentas" && (
        <div className="space-y-4">
          <input value={filter} onChange={(e) => setFilter(e.target.value)} placeholder="Filtrar ferramentas…" className={`${inputCls} max-w-xs`} />
          {grouped.map(([name, list]) => (
            <Card key={name} title={`${name} · ${list.length}`}>
              <ul className="divide-y divide-line">
                {list.map((t) => (
                  <li key={t.key} className="flex flex-wrap items-center gap-3 py-2">
                    <div className="min-w-0 flex-1">
                      <p className="flex items-center gap-2 font-mono text-xs">{t.key}{t.destructive && <Badge tone="warn">pode alterar/apagar</Badge>}</p>
                      {t.description && <p className="mt-0.5 line-clamp-2 text-xs text-muted">{t.description}</p>}
                    </div>
                    <div className="flex rounded-lg border border-line p-0.5 text-[11px]" role="radiogroup" aria-label={`Permissão de ${t.key}`}>
                      {PERM.map((p) => (
                        <button key={p.v} role="radio" aria-checked={t.permission === p.v} disabled={busy} onClick={() => t.permission !== p.v && setPermission(t.key, p.v)}
                          className={`rounded-md px-2 py-1 transition ${t.permission === p.v ? (p.v === "deny" ? "bg-danger text-white" : p.v === "ask" ? "bg-warn text-white" : "bg-accent text-accent-ink") : "text-muted hover:text-ink"}`}>
                          {p.label}
                        </button>
                      ))}
                    </div>
                  </li>
                ))}
              </ul>
            </Card>
          ))}
        </div>
      )}

      {tab === "aprovacoes" && (
        approvals.length === 0 ? <Empty>Nenhum pedido de aprovação.</Empty> : (
          <ul className="space-y-2">
            {approvals.map((a) => (
              <li key={a.id} className={`rounded-xl border bg-panel p-3 ${a.status === "pending" ? "border-warn" : "border-line"}`}>
                <div className="flex flex-wrap items-center gap-2 text-sm">
                  <span className="font-mono text-xs text-faint">#{a.id}</span>
                  <span className="font-mono text-xs">{a.toolKey}</span>
                  <Badge tone={STATUS_TONE[a.status] ?? "neutral"}>{{ pending: "aguardando", approved: "aprovada", denied: "recusada", expired: "expirada" }[a.status] ?? a.status}</Badge>
                  <span className="ml-auto text-[11px] text-faint">{a.conversationId.startsWith("web:") ? "painel" : "WhatsApp"} · {fmt(a.createdAt)}{a.status === "pending" && ` · expira ${fmt(a.expiresAt)}`}</span>
                </div>
                <pre className="thin-scroll mt-2 max-h-40 overflow-auto rounded-lg bg-raised p-2 font-mono text-[11px]">{a.args}</pre>
                {a.result && <p className="mt-2 text-xs text-muted">{a.result}</p>}
                {a.status === "pending" && (
                  <div className="mt-2 flex gap-2">
                    <Button size="sm" disabled={busy} onClick={() => decide(a.id, "approve")}>Aprovar e executar</Button>
                    <Button size="sm" variant="danger" disabled={busy} onClick={() => decide(a.id, "deny")}>Recusar</Button>
                  </div>
                )}
              </li>
            ))}
          </ul>
        )
      )}

      {tab === "registro" && (
        events.length === 0 ? <Empty>Nenhuma chamada de ferramenta ainda.</Empty> : (
          <div className="overflow-x-auto rounded-xl border border-line bg-panel">
            <table className="w-full text-xs">
              <thead className="bg-raised text-left text-muted">
                <tr><th className="px-3 py-2">Quando</th><th className="px-3 py-2">Ferramenta</th><th className="px-3 py-2">Status</th><th className="px-3 py-2">Onde</th><th className="px-3 py-2">Dados → resultado</th></tr>
              </thead>
              <tbody className="divide-y divide-line">
                {events.map((e) => (
                  <tr key={e.id} className="align-top">
                    <td className="whitespace-nowrap px-3 py-2 text-faint">{fmt(e.createdAt)}</td>
                    <td className="px-3 py-2 font-mono">{e.toolKey}</td>
                    <td className="px-3 py-2"><Badge tone={STATUS_TONE[e.status] ?? "neutral"}>{e.status}</Badge></td>
                    <td className="whitespace-nowrap px-3 py-2 text-faint">{e.conversationId.startsWith("web:") ? "painel" : "WhatsApp"}{e.model ? ` · ${e.model}` : ""}</td>
                    <td className="max-w-md px-3 py-2"><span className="text-muted">{e.args}</span>{e.result && <> <span className="text-faint">→</span> {e.result}</>}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )
      )}

      {adding && <AddServer onClose={() => setAdding(false)} onAdded={async (name) => { setAdding(false); setMsg({ kind: "ok", text: `${name} conectado. Confira as permissões em Ferramentas.` }); setTab("ferramentas"); await load(); }} />}
    </div>
  );
}

function AddServer({ onClose, onAdded }: { onClose: () => void; onAdded: (name: string) => void }) {
  const [f, setF] = useState({ name: "", url: "https://", authType: "bearer", authHeader: "", credential: "", enabledWeb: true, enabledWhatsapp: false });
  const { busy, msg, run } = useAction();
  return (
    <Modal title="Adicionar servidor MCP" onClose={onClose}>
      <form className="space-y-3" onSubmit={(e) => { e.preventDefault(); run(async () => { const s = await api<McpServer>("mcp/servers", { method: "POST", body: JSON.stringify({ ...f, authHeader: f.authType === "header" ? f.authHeader : null, credential: f.authType === "none" ? null : f.credential }) }); onAdded(s.name); }); }}>
        <Field label="Nome"><input required maxLength={80} value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} placeholder="Doop" className={inputCls} /></Field>
        <Field label="Endereço (HTTPS)" hint="Só https://. Endereços internos da VPS são recusados.">
          <input required type="url" pattern="https://.*" maxLength={500} value={f.url} onChange={(e) => setF({ ...f, url: e.target.value })} className={inputCls} />
        </Field>
        <Field label="Autenticação">
          <select value={f.authType} onChange={(e) => setF({ ...f, authType: e.target.value })} className={inputCls}>
            <option value="bearer">Token (Authorization: Bearer)</option>
            <option value="header">Cabeçalho próprio</option>
            <option value="none">Nenhuma</option>
          </select>
        </Field>
        {f.authType === "header" && (
          <Field label="Nome do cabeçalho"><input required pattern="[A-Za-z0-9-]{1,60}" value={f.authHeader} onChange={(e) => setF({ ...f, authHeader: e.target.value })} placeholder="X-API-Key" className={inputCls} /></Field>
        )}
        {f.authType !== "none" && (
          <Field label="Credencial" hint="Criptografada no banco (AES-256-GCM). Nunca vai para o modelo nem volta para a tela.">
            <input required type="password" maxLength={4000} value={f.credential} onChange={(e) => setF({ ...f, credential: e.target.value })} autoComplete="off" className={inputCls} />
          </Field>
        )}
        <div className="flex gap-5 text-sm">
          <label className="flex items-center gap-2"><Toggle checked={f.enabledWeb} onChange={(v) => setF({ ...f, enabledWeb: v })} label="Chat do painel" /> Chat do painel</label>
          <label className="flex items-center gap-2"><Toggle checked={f.enabledWhatsapp} onChange={(v) => setF({ ...f, enabledWhatsapp: v })} label="WhatsApp" /> WhatsApp</label>
        </div>
        <p className="text-[11px] text-faint">Ferramentas de leitura entram liberadas; as que apagam, publicam ou enviam entram como “Perguntar antes”.</p>
        <Notice msg={msg} />
        <div className="flex justify-end gap-2"><Button type="button" variant="ghost" onClick={onClose}>Cancelar</Button><Button type="submit" disabled={busy}>{busy ? "Conectando…" : "Conectar"}</Button></div>
      </form>
    </Modal>
  );
}
