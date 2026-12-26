"use client";

import { useCallback, useEffect, useMemo, useState } from "react";
import { api, fmt, type Approval, type McpServer, type McpTraceEntry, type Permission, type Tool, type ToolEvent } from "@/lib/api";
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

/** Endereço que o Google/servidor OAuth chama de volta. Cadastre este valor em "Authorized redirect URIs". */
function callbackUrl(): string {
  return `${window.location.origin}/api/mcp-oauth/callback`;
}

/** Leva o navegador à tela de consentimento (Autorizar/Reconectar). */
async function authorize(id: number) {
  const r = await api<{ authorizeUrl: string }>(`mcp/servers/${id}/oauth/start`, { method: "POST", body: JSON.stringify({ redirectUri: callbackUrl() }) });
  window.location.href = r.authorizeUrl;
}

const PAGE_SERVIDORES = 20;
const PAGE_OUTRAS = 10;

/** Fatia a lista na página atual (a página é limitada ao que existe). */
function paginar<T>(list: T[], page: number, size: number) {
  const pages = Math.max(1, Math.ceil(list.length / size));
  const cur = Math.min(page, pages - 1);
  return { items: list.slice(cur * size, cur * size + size), cur, pages, total: list.length };
}

function Pager({ cur, pages, total, onChange }: { cur: number; pages: number; total: number; onChange: (p: number) => void }) {
  if (pages <= 1) return null;
  return (
    <div className="mt-3 flex items-center justify-between gap-2 text-xs text-muted">
      <span>{total} itens · página {cur + 1} de {pages}</span>
      <div className="flex gap-2">
        <Button size="sm" variant="ghost" disabled={cur === 0} onClick={() => onChange(cur - 1)}>Anterior</Button>
        <Button size="sm" variant="ghost" disabled={cur >= pages - 1} onClick={() => onChange(cur + 1)}>Próxima</Button>
      </div>
    </div>
  );
}

/** Null = a conversa foi excluída: ficam só os metadados. */
const origem = (id: string | null) => (!id ? "conversa excluída" : id.startsWith("web:") ? "painel" : "WhatsApp");

export function McpsView() {
  const [servers, setServers] = useState<McpServer[]>([]);
  const [tools, setTools] = useState<Tool[]>([]);
  const [approvals, setApprovals] = useState<Approval[]>([]);
  const [events, setEvents] = useState<ToolEvent[]>([]);
  const [tab, setTab] = useState<"servidores" | "ferramentas" | "aprovacoes" | "registro">("servidores");
  const [adding, setAdding] = useState(false);
  const [filter, setFilter] = useState("");
  const [nameFilter, setNameFilter] = useState("");
  const [pages, setPages] = useState({ servidores: 0, ferramentas: 0, aprovacoes: 0, registro: 0 });
  const setPage = (k: keyof typeof pages, p: number) => setPages((x) => ({ ...x, [k]: p }));
  const [trace, setTrace] = useState<{ server: McpServer; entries: McpTraceEntry[] } | null>(null);
  const { busy, msg, setMsg, run } = useAction();

  const load = useCallback(async () => {
    const [s, t, a, e] = await Promise.all([
      api<McpServer[]>("mcp/servers"), api<Tool[]>("tools"), api<Approval[]>("approvals?limit=30"), api<ToolEvent[]>("tools/events?limit=80"),
    ]);
    setServers(s); setTools(t); setApprovals(a); setEvents(e);
  }, []);
  useEffect(() => { load().catch((e: Error) => setMsg({ kind: "err", text: e.message })); }, [load, setMsg]);

  // volta do OAuth (/mcps?oauth=ok|erro): mostra o resultado uma vez e limpa o endereço
  useEffect(() => {
    const r = new URLSearchParams(window.location.search).get("oauth");
    if (!r) return;
    window.history.replaceState(null, "", window.location.pathname);
    setMsg(r === "ok"
      ? { kind: "ok", text: "Conta conectada. Confira as permissões em Ferramentas." }
      : { kind: "err", text: "Não consegui concluir a autorização. Veja o erro no cartão do servidor e use Reconectar." });
  }, [setMsg]);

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

  const serversShown = useMemo(() => {
    const q = nameFilter.trim().toLowerCase();
    return q ? servers.filter((s) => s.name.toLowerCase().includes(q)) : servers;
  }, [servers, nameFilter]);
  const serversPage = paginar(serversShown, pages.servidores, PAGE_SERVIDORES);
  const approvalsPage = paginar(approvals, pages.aprovacoes, PAGE_OUTRAS);
  const eventsPage = paginar(events, pages.registro, PAGE_OUTRAS);

  const toolsFiltered = useMemo(
    () => tools.filter((t) => !filter || t.key.toLowerCase().includes(filter.toLowerCase())),
    [tools, filter],
  );
  const toolsPage = paginar(toolsFiltered, pages.ferramentas, PAGE_OUTRAS);

  const grouped = useMemo(() => {
    const groups = new Map<string, Tool[]>();
    for (const t of toolsPage.items) {
      const name = t.serverId == null ? "Skills do Geomis" : servers.find((s) => s.id === t.serverId)?.name ?? "MCP";
      groups.set(name, [...(groups.get(name) ?? []), t]);
    }
    return [...groups.entries()];
  }, [toolsPage.items, servers]);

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
          <div>
          <input value={nameFilter} onChange={(e) => { setNameFilter(e.target.value); setPage("servidores", 0); }} placeholder="Filtrar por nome…" aria-label="Filtrar por nome" className={`${inputCls} mb-3 max-w-xs`} />
          {serversShown.length === 0 && <Empty>Nenhum servidor com esse nome.</Empty>}
          <div className="grid gap-3 @4xl:grid-cols-2">
            {serversPage.items.map((s) => (
              <Card key={s.id} title={<span className="flex items-center gap-2">{s.name} <Badge tone={s.status === "ok" ? "ok" : s.status === "needs_auth" ? "warn" : "danger"}>{s.status === "ok" ? "conectado" : s.status === "needs_auth" ? "autorizar" : "erro"}</Badge></span>}
                actions={<>
                  <Button size="sm" variant="ghost" disabled={busy} onClick={() => run(async () => { await api(`mcp/servers/${s.id}/refresh`, { method: "POST" }); await load(); }, "Ferramentas atualizadas.")}><Icon name="refresh" className="h-3.5 w-3.5" /></Button>
                  <Button size="sm" variant="ghost" disabled={busy} onClick={() => confirm(`Remover o MCP ${s.name}? As permissões das ferramentas dele somem junto.`) && run(async () => { await api(`mcp/servers/${s.id}`, { method: "DELETE" }); await load(); }, "MCP removido.")}><Icon name="trash" className="h-3.5 w-3.5" /></Button>
                </>}>
                <dl className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-1 text-xs">
                  <dt className="text-faint">Endereço</dt><dd className="truncate font-mono">{s.url}</dd>
                  <dt className="text-faint">Prefixo</dt><dd className="font-mono">{s.slug}__</dd>
                  <dt className="text-faint">Credencial</dt>
                  <dd className="flex flex-wrap items-center gap-2">
                    {s.authType === "none" ? "nenhuma" : s.authType === "azure_devops" ? <>
                      <span className="font-mono">{s.credentialHint}</span><span className="text-faint">(PAT do Azure DevOps)</span>
                      <button className="text-accent hover:underline" onClick={() => { const c = prompt("Novo PAT (fica criptografado; nunca é mostrado de novo):"); if (c) run(async () => { await api(`mcp/servers/${s.id}/credential`, { method: "PUT", body: JSON.stringify({ credential: c }) }); await load(); }, "PAT trocado."); }}>trocar</button>
                      <button className="text-accent hover:underline" disabled={busy} onClick={() => run(async () => { const t = await api<{ projects: string[] }>(`mcp/servers/${s.id}/test`, { method: "POST" }); setMsg({ kind: "ok", text: `Conexão ok. ${t.projects.length} projeto(s): ${t.projects.slice(0, 15).join(", ")}${t.projects.length > 15 ? "…" : ""}` }); })}>Testar conexão</button>
                    </> : s.authType === "oauth" ? <>
                      <span>OAuth 2.0 · {s.oauthConnected ? "conta conectada" : "não autorizado"}</span>
                      <Button size="sm" variant={s.status === "needs_auth" ? "primary" : "ghost"} disabled={busy} onClick={() => run(() => authorize(s.id))}>{s.oauthConnected ? "Reconectar" : "Autorizar"}</Button>
                    </> : s.authType === "headers" ? <>
                      <span className="font-mono">{s.headerNames.join(", ")}</span><span className="text-faint">(cabeçalhos próprios)</span>
                    </> : <><span className="font-mono">{s.credentialHint}</span><span className="text-faint">({s.authType === "bearer" ? "Bearer" : s.authHeader})</span>
                      <button className="text-accent hover:underline" onClick={() => { const c = prompt("Nova credencial (fica criptografada; nunca é mostrada de novo):"); if (c) run(async () => { await api(`mcp/servers/${s.id}/credential`, { method: "PUT", body: JSON.stringify({ credential: c }) }); await load(); }, "Credencial trocada."); }}>trocar</button></>}
                  </dd>
                  {s.authType === "azure_devops" && <><dt className="text-faint">Projeto padrão</dt><dd>{s.defaultProject || "—"}</dd></>}
                  {s.authType === "oauth" && <><dt className="text-faint">Escopos</dt><dd className="break-all font-mono">{s.oauthScopes || "—"}</dd></>}
                  <dt className="text-faint">Ferramentas</dt><dd>{s.toolCount}</dd>
                  <dt className="text-faint">Último uso</dt><dd>{fmt(s.lastUsedAt)}</dd>
                </dl>
                {s.lastError && <p className={`mt-2 text-xs ${s.status === "needs_auth" ? "text-warn" : "text-danger"}`}>{s.lastError}</p>}
                <div className="mt-3 flex flex-wrap items-center gap-3 border-t border-line pt-3 text-xs">
                  <span className="text-faint">Diagnóstico:</span>
                  <button className="text-accent hover:underline" disabled={busy}
                    onClick={() => confirm("Ligar o diagnóstico deste MCP por 1 h (ou 50 trocas)? Tokens e segredos são mascarados; tudo some em 24 h.") && run(async () => { await api(`mcp/servers/${s.id}/trace`, { method: "POST" }); await load(); }, "Diagnóstico ligado por 1 h.")}>
                    {s.traceActive ? "religar por 1 h" : "Diagnóstico por 1 h"}
                  </button>
                  {s.traceActive && <Badge tone="warn">ligado</Badge>}
                  {(s.traceActive || s.traceCount > 0) && <>
                    <button className="text-accent hover:underline" onClick={() => run(async () => { setTrace({ server: s, entries: await api<McpTraceEntry[]>(`mcp/servers/${s.id}/trace`) }); })}>ver diagnóstico ({s.traceCount})</button>
                    <button className="text-accent hover:underline" disabled={busy} onClick={() => run(async () => { await api(`mcp/servers/${s.id}/trace`, { method: "DELETE" }); await load(); }, "Diagnóstico limpo.")}>limpar</button>
                  </>}
                </div>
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
          <Pager cur={serversPage.cur} pages={serversPage.pages} total={serversPage.total} onChange={(p) => setPage("servidores", p)} />
          </div>
        )
      )}

      {tab === "ferramentas" && (
        <div className="space-y-4">
          <input value={filter} onChange={(e) => { setFilter(e.target.value); setPage("ferramentas", 0); }} placeholder="Filtrar por nome…" aria-label="Filtrar por nome" className={`${inputCls} max-w-xs`} />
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
          <Pager cur={toolsPage.cur} pages={toolsPage.pages} total={toolsPage.total} onChange={(p) => setPage("ferramentas", p)} />
        </div>
      )}

      {tab === "aprovacoes" && (
        approvals.length === 0 ? <Empty>Nenhum pedido de aprovação.</Empty> : (
          <div>
          <ul className="space-y-2">
            {approvalsPage.items.map((a) => (
              <li key={a.id} className={`rounded-xl border bg-panel p-3 ${a.status === "pending" ? "border-warn" : "border-line"}`}>
                <div className="flex flex-wrap items-center gap-2 text-sm">
                  <span className="font-mono text-xs text-faint">#{a.id}</span>
                  <span className="font-mono text-xs">{a.toolKey}</span>
                  <Badge tone={STATUS_TONE[a.status] ?? "neutral"}>{{ pending: "aguardando", approved: "aprovada", denied: "recusada", expired: "expirada" }[a.status] ?? a.status}</Badge>
                  <span className="ml-auto text-[11px] text-faint">{origem(a.conversationId)} · {fmt(a.createdAt)}{a.status === "pending" && ` · expira ${fmt(a.expiresAt)}`}</span>
                </div>
                {a.summary && <p className="mt-2 whitespace-pre-line text-xs font-medium">{a.summary}</p>}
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
          <Pager cur={approvalsPage.cur} pages={approvalsPage.pages} total={approvalsPage.total} onChange={(p) => setPage("aprovacoes", p)} />
          </div>
        )
      )}

      {tab === "registro" && (
        events.length === 0 ? <Empty>Nenhuma chamada de ferramenta ainda.</Empty> : (
          <div>
          <div className="overflow-x-auto rounded-xl border border-line bg-panel">
            <table className="w-full text-xs">
              <thead className="bg-raised text-left text-muted">
                <tr><th className="px-3 py-2">Quando</th><th className="px-3 py-2">Ferramenta</th><th className="px-3 py-2">Status</th><th className="px-3 py-2">Onde</th><th className="px-3 py-2">Dados → resultado</th></tr>
              </thead>
              <tbody className="divide-y divide-line">
                {eventsPage.items.map((e) => (
                  <tr key={e.id} className="align-top">
                    <td className="whitespace-nowrap px-3 py-2 text-faint">{fmt(e.createdAt)}</td>
                    <td className="px-3 py-2 font-mono">{e.toolKey}</td>
                    <td className="px-3 py-2"><Badge tone={STATUS_TONE[e.status] ?? "neutral"}>{e.status}</Badge></td>
                    <td className="whitespace-nowrap px-3 py-2 text-faint">{origem(e.conversationId)}{e.model ? ` · ${e.model}` : ""}</td>
                    <td className="max-w-md px-3 py-2"><span className="text-muted">{e.args}</span>{e.result && <> <span className="text-faint">→</span> {e.result}</>}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <Pager cur={eventsPage.cur} pages={eventsPage.pages} total={eventsPage.total} onChange={(p) => setPage("registro", p)} />
          </div>
        )
      )}

      {trace && (
        <Modal title={`Diagnóstico · ${trace.server.name}`} wide onClose={() => setTrace(null)}>
          <p className="mb-2 text-xs text-faint">Últimas trocas (máx. 50). Segredos mascarados, corpo cortado em 8 KB. Some sozinho em 24 h.</p>
          {trace.entries.length === 0 ? <Empty>Nenhuma troca registrada ainda.</Empty> : (
            <ol className="space-y-2">
              {trace.entries.map((e, i) => (
                <li key={i} className="rounded-lg border border-line p-2 text-xs">
                  <div className="flex flex-wrap gap-x-3 gap-y-1 text-faint">
                    <span>{fmt(e.at)}</span><span>{e.path}</span><span>{e.direction}</span>
                    <span className="font-mono">{e.method ?? "resposta"}{e.id ? ` #${e.id}` : ""}</span>
                    {e.status != null && <span>HTTP {e.status}</span>}
                    <span className="font-mono">MCP-Protocol-Version: {e.protocolVersion ?? "—"}</span>
                    <span className="font-mono">Mcp-Session-Id: {e.sessionId ?? "—"}</span>
                  </div>
                  <pre className="mt-1 max-h-48 overflow-auto whitespace-pre-wrap break-all font-mono">{e.body}</pre>
                </li>
              ))}
            </ol>
          )}
        </Modal>
      )}
      {adding && <AddServer onClose={() => setAdding(false)} onAdded={async (name, oauthError) => { setAdding(false); if (oauthError) setMsg({ kind: "err", text: `${name} salvo, mas não consegui abrir a autorização: ${oauthError}. Use Autorizar no cartão.` }); else { setMsg({ kind: "ok", text: `${name} conectado. Confira as permissões em Ferramentas.` }); setTab("ferramentas"); } await load(); }} />}
    </div>
  );
}

type HeaderRow = { name: string; value: string };

function AddServer({ onClose, onAdded }: { onClose: () => void; onAdded: (name: string, oauthError?: string) => void }) {
  const [f, setF] = useState({ name: "", url: "https://", authType: "bearer", credential: "", defaultProject: "", enabledWeb: true, enabledWhatsapp: false });
  const [headers, setHeaders] = useState<HeaderRow[]>([{ name: "", value: "" }]);
  const [o, setO] = useState({ clientId: "", clientSecret: "", scopes: "", authorizeUrl: "", tokenUrl: "" });
  const { busy, msg, run } = useAction();
  const [copied, setCopied] = useState(false);
  const redirect = typeof window === "undefined" ? "" : callbackUrl();

  function body() {
    const base = { name: f.name, url: f.url, authType: f.authType, enabledWeb: f.enabledWeb, enabledWhatsapp: f.enabledWhatsapp };
    if (f.authType === "bearer") return { ...base, credential: f.credential };
    if (f.authType === "azure_devops") return { ...base, credential: f.credential, defaultProject: f.defaultProject || null };
    if (f.authType === "headers") return { ...base, headers };
    if (f.authType === "oauth") return { ...base, oauth: { ...o, authorizeUrl: o.authorizeUrl || null, tokenUrl: o.tokenUrl || null } };
    return base;
  }

  return (
    <Modal title="Adicionar servidor MCP" onClose={onClose}>
      <form className="space-y-3" onSubmit={(e) => {
        e.preventDefault();
        run(async () => {
          const s = await api<McpServer>("mcp/servers", { method: "POST", body: JSON.stringify(body()) });
          if (f.authType !== "oauth") return onAdded(s.name);
          // OAuth: o servidor já está salvo; falta o consentimento. Se algo falhar aqui, o cartão tem o botão Autorizar.
          try { await authorize(s.id); } catch (err) { onAdded(s.name, (err as Error).message); }
        });
      }}>
        <Field label="Nome"><input required maxLength={80} value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} placeholder="Doop" className={inputCls} /></Field>
        <Field label="Endereço (HTTPS)" hint="Só https://. Endereços internos da VPS são recusados.">
          <input required type="url" pattern={f.authType === "azure_devops" ? "https://dev\\.azure\\.com/[A-Za-z0-9][A-Za-z0-9._-]*/?" : "https://.*"} maxLength={500} value={f.url} onChange={(e) => setF({ ...f, url: e.target.value })} className={inputCls} />
        </Field>
        <Field label="Autenticação">
          <select value={f.authType} onChange={(e) => setF({ ...f, authType: e.target.value })} className={inputCls}>
            <option value="bearer">Token (Authorization: Bearer)</option>
            <option value="headers">Cabeçalhos próprios (um ou mais)</option>
            <option value="oauth">OAuth 2.0 (ex.: Google Calendar)</option>
            <option value="azure_devops">Azure DevOps (URL da organização + PAT)</option>
            <option value="none">Nenhuma</option>
          </select>
        </Field>
        {f.authType === "bearer" && (
          <Field label="Credencial" hint="Criptografada no banco (AES-256-GCM). Nunca vai para o modelo nem volta para a tela.">
            <input required type="password" maxLength={4000} value={f.credential} onChange={(e) => setF({ ...f, credential: e.target.value })} autoComplete="off" className={inputCls} />
          </Field>
        )}
        {f.authType === "azure_devops" && (
          <div className="space-y-3 rounded-lg border border-line p-3">
            <p className="text-[11px] text-faint">Use o endereço da organização, ex.: https://dev.azure.com/minha-empresa. Crie um PAT com os escopos Work Items (Read &amp; Write), Code (Read), Build (Read) e Project and Team (Read). Ao conectar, o Geomis lista os projetos para testar.</p>
            <Field label="PAT" hint="Criptografado no banco (AES-256-GCM). Nunca vai para o modelo nem volta para a tela.">
              <input required type="password" maxLength={200} value={f.credential} onChange={(e) => setF({ ...f, credential: e.target.value })} autoComplete="off" className={inputCls} />
            </Field>
            <Field label="Projeto padrão (opcional)" hint="Usado quando o pedido não diz o projeto.">
              <input maxLength={200} value={f.defaultProject} onChange={(e) => setF({ ...f, defaultProject: e.target.value })} className={inputCls} />
            </Field>
          </div>
        )}
        {f.authType === "headers" && (
          <div className="space-y-2">
            {headers.map((h, i) => (
              <div key={i} className="flex gap-2">
                <input required aria-label="Nome do cabeçalho" pattern="[A-Za-z0-9\-]{1,60}" maxLength={60} value={h.name} placeholder="X-API-Key" className={`${inputCls} w-2/5`}
                  onChange={(e) => setHeaders(headers.map((x, j) => (j === i ? { ...x, name: e.target.value } : x)))} />
                <input required aria-label="Valor do cabeçalho" type="password" maxLength={4000} value={h.value} placeholder="valor" autoComplete="off" className={inputCls}
                  onChange={(e) => setHeaders(headers.map((x, j) => (j === i ? { ...x, value: e.target.value } : x)))} />
                {headers.length > 1 && <Button type="button" size="sm" variant="ghost" aria-label="Remover cabeçalho" onClick={() => setHeaders(headers.filter((_, j) => j !== i))}><Icon name="trash" className="h-3.5 w-3.5" /></Button>}
              </div>
            ))}
            {headers.length < 10 && <Button type="button" size="sm" variant="ghost" onClick={() => setHeaders([...headers, { name: "", value: "" }])}><Icon name="plus" className="h-3.5 w-3.5" /> Cabeçalho</Button>}
            <p className="text-[11px] text-faint">Os valores ficam criptografados (AES-256-GCM) e nunca voltam para a tela. Host, Cookie, Content-* e Mcp-* são recusados.</p>
          </div>
        )}
        {f.authType === "oauth" && (
          <div className="space-y-3 rounded-lg border border-line p-3">
            <Field label="URL de retorno (callback) do Geomis" hint="Cadastre este endereço em “Authorized redirect URIs” do cliente OAuth (Google Cloud › Credenciais) antes de autorizar.">
              <div className="flex gap-2">
                <input readOnly value={redirect} onFocus={(e) => e.currentTarget.select()} className={`${inputCls} font-mono text-xs`} />
                <Button type="button" size="sm" variant="ghost" onClick={() => { void navigator.clipboard?.writeText(redirect); setCopied(true); }}>{copied ? "Copiado" : "Copiar"}</Button>
              </div>
            </Field>
            <Field label="Client ID"><input required maxLength={500} value={o.clientId} onChange={(e) => setO({ ...o, clientId: e.target.value })} autoComplete="off" className={inputCls} /></Field>
            <Field label="Client Secret" hint="Criptografado no banco. Nunca volta para a tela.">
              <input required type="password" maxLength={500} value={o.clientSecret} onChange={(e) => setO({ ...o, clientSecret: e.target.value })} autoComplete="off" className={inputCls} />
            </Field>
            <Field label="Escopos" hint="Separe por espaço ou linha. No Google, o nome curto basta (ex.: calendar.events); o Geomis completa a URL.">
              <textarea rows={3} maxLength={1000} value={o.scopes} onChange={(e) => setO({ ...o, scopes: e.target.value })} placeholder={"calendar.calendarlist.readonly\ncalendar.events.freebusy\ncalendar.events.readonly\ncalendar.events"} className={`${inputCls} font-mono text-xs`} />
            </Field>
            <details className="text-sm">
              <summary className="cursor-pointer text-muted">Outro servidor OAuth (opcional)</summary>
              <div className="mt-2 space-y-3">
                <Field label="URL de autorização" hint="Vazio = Google."><input type="url" maxLength={500} value={o.authorizeUrl} onChange={(e) => setO({ ...o, authorizeUrl: e.target.value })} placeholder="https://accounts.google.com/o/oauth2/v2/auth" className={inputCls} /></Field>
                <Field label="URL do token" hint="Vazio = Google."><input type="url" maxLength={500} value={o.tokenUrl} onChange={(e) => setO({ ...o, tokenUrl: e.target.value })} placeholder="https://oauth2.googleapis.com/token" className={inputCls} /></Field>
              </div>
            </details>
            <p className="text-[11px] text-faint">Ao salvar, você vai para a tela de consentimento. O Geomis guarda o refresh token e renova o acesso sozinho; se a renovação falhar, aparece o botão Reconectar.</p>
          </div>
        )}
        <div className="flex gap-5 text-sm">
          <label className="flex items-center gap-2"><Toggle checked={f.enabledWeb} onChange={(v) => setF({ ...f, enabledWeb: v })} label="Chat do painel" /> Chat do painel</label>
          <label className="flex items-center gap-2"><Toggle checked={f.enabledWhatsapp} onChange={(v) => setF({ ...f, enabledWhatsapp: v })} label="WhatsApp" /> WhatsApp</label>
        </div>
        <p className="text-[11px] text-faint">Ferramentas de leitura entram liberadas; as que apagam, publicam ou enviam entram como “Perguntar antes”.</p>
        <Notice msg={msg} />
        <div className="flex justify-end gap-2"><Button type="button" variant="ghost" onClick={onClose}>Cancelar</Button><Button type="submit" disabled={busy}>{busy ? "Conectando…" : f.authType === "oauth" ? "Salvar e autorizar" : "Conectar"}</Button></div>
      </form>
    </Modal>
  );
}
