"use client";

import { useCallback, useEffect, useState } from "react";
import { api, fmt, type Acesso, type Site, type SiteFileInfo, type SiteFileVersion } from "@/lib/api";
import { siteUrl, useShareContext, useWorkspace } from "@/lib/workspace";
import { Badge, Button, Empty, Field, Modal, Notice, ViewHeader, inputCls, useAction } from "@/components/ui";
import { Icon } from "@/components/icons";

const ACESSO_LABEL: Record<Acesso, string> = { publico: "Público", senha: "Senha", login: "Só eu (login)" };
const ACESSO_TONE: Record<Acesso, "ok" | "warn" | "neutral"> = { publico: "ok", senha: "warn", login: "neutral" };

export function SitesView() {
  const { sitesBase } = useWorkspace();
  const [sites, setSites] = useState<Site[]>([]);
  const [slug, setSlug] = useState<string | null>(null);
  const [files, setFiles] = useState<SiteFileInfo[]>([]);
  const [file, setFile] = useState<{ path: string; content: string } | null>(null);
  const [draft, setDraft] = useState("");
  const [tab, setTab] = useState<"preview" | "code">("preview");
  const [previewKey, setPreviewKey] = useState(0);
  const [creating, setCreating] = useState(false);
  const [access, setAccess] = useState(false);
  const [history, setHistory] = useState(false);
  const { busy, msg, setMsg, run } = useAction();

  const site = sites.find((s) => s.slug === slug) ?? null;
  const url = site ? siteUrl(site.slug, sitesBase) : null;

  const loadSites = useCallback(async () => {
    const s = await api<Site[]>("sites");
    setSites(s);
    setSlug((cur) => (cur && s.some((x) => x.slug === cur) ? cur : s[0]?.slug ?? null));
  }, []);
  const loadFiles = useCallback(async () => {
    if (!slug) { setFiles([]); setFile(null); return; }
    setFiles(await api<SiteFileInfo[]>(`sites/${slug}/files`));
  }, [slug]);

  useEffect(() => { loadSites().catch((e: Error) => setMsg({ kind: "err", text: e.message })); }, [loadSites, setMsg]);
  useEffect(() => { setFile(null); loadFiles().catch(() => {}); }, [loadFiles]);

  useShareContext(
    site ? `Site · ${site.slug}` : "Sites",
    site
      ? `Site "${site.titulo}" (${site.slug}), acesso ${site.acesso}${url ? `, endereço ${url}` : ""}.\nArquivos: ${files.map((f) => f.path).join(", ") || "nenhum"}`
        + (file ? `\n\nArquivo aberto ${file.path}:\n${draft.slice(0, 4500)}` : "")
      : sites.length ? `Sites: ${sites.map((s) => `${s.slug} (${s.acesso})`).join(", ")}` : "Nenhum site.",
  );

  async function openFile(path: string) {
    await run(async () => {
      const f = await api<{ path: string; content: string }>(`sites/${slug}/file?path=${encodeURIComponent(path)}`);
      setFile(f);
      setDraft(f.content);
      setTab("code");
    });
  }

  async function saveFile() {
    if (!file || !slug) return;
    await run(async () => {
      const f = await api<{ path: string; content: string }>(`sites/${slug}/file`, { method: "PUT", body: JSON.stringify({ path: file.path, content: draft }) });
      setFile(f);
      setPreviewKey((k) => k + 1);
      await loadFiles();
    }, "Arquivo salvo. Já está no ar (conforme o acesso do site).");
  }

  return (
    <div className="@container flex h-full min-h-0 flex-col">
      <ViewHeader
        title="Sites"
        subtitle="Sites estáticos, um subdomínio cada. Peça no chat: “cria uma landing page de vendas”."
        actions={<Button size="sm" onClick={() => setCreating(true)}><Icon name="plus" className="h-3.5 w-3.5" /> Novo site</Button>}
      />
      <div className="mb-3"><Notice msg={msg} onClose={() => setMsg(null)} /></div>

      {sites.length === 0 ? (
        <Empty>Nenhum site ainda.</Empty>
      ) : (
        <div className="flex min-h-0 flex-1 flex-col gap-3 @3xl:flex-row">
          <aside className="flex shrink-0 flex-col gap-3 @3xl:w-60">
            <ul className="space-y-1">
              {sites.map((s) => (
                <li key={s.slug}>
                  <button
                    onClick={() => setSlug(s.slug)}
                    className={`w-full rounded-lg border px-3 py-2 text-left transition ${s.slug === slug ? "border-accent bg-accent-soft" : "border-line bg-panel hover:border-accent"}`}
                  >
                    <span className="flex items-center justify-between gap-2">
                      <span className="truncate text-sm font-medium">{s.titulo}</span>
                      <Badge tone={ACESSO_TONE[s.acesso]}>{ACESSO_LABEL[s.acesso]}</Badge>
                    </span>
                    <span className="block truncate font-mono text-[11px] text-faint">{s.slug}</span>
                  </button>
                </li>
              ))}
            </ul>
            {site && (
              <div className="rounded-xl border border-line bg-panel p-3">
                <p className="mb-2 text-xs font-semibold uppercase tracking-wide text-muted">Arquivos</p>
                <ul className="thin-scroll max-h-56 space-y-0.5 overflow-auto">
                  {files.map((f) => (
                    <li key={f.path} className="group flex items-center gap-1">
                      <button onClick={() => openFile(f.path)} className={`flex-1 truncate rounded px-1.5 py-1 text-left font-mono text-xs hover:bg-raised ${file?.path === f.path ? "text-accent" : ""}`}>{f.path}</button>
                      <button
                        onClick={() => confirm(`Apagar ${f.path}?`) && run(async () => { await api(`sites/${slug}/file/delete`, { method: "POST", body: JSON.stringify({ path: f.path }) }); if (file?.path === f.path) setFile(null); await loadFiles(); setPreviewKey((k) => k + 1); })}
                        className="hidden rounded p-0.5 text-faint hover:text-danger group-hover:block" aria-label="Apagar"
                      ><Icon name="trash" className="h-3 w-3" /></button>
                    </li>
                  ))}
                </ul>
                <Button size="sm" variant="outline" className="mt-2 w-full"
                  onClick={() => { const p = prompt("Caminho do novo arquivo (ex.: sobre.html, css/estilo.css):")?.trim(); if (p) run(async () => { await api(`sites/${slug}/file`, { method: "PUT", body: JSON.stringify({ path: p, content: "" }) }); await loadFiles(); await openFile(p); }); }}>
                  + Arquivo
                </Button>
              </div>
            )}
          </aside>

          {site && (
            <section className="flex min-h-[420px] min-w-0 flex-1 flex-col rounded-xl border border-line bg-panel">
              <div className="flex flex-wrap items-center gap-2 border-b border-line px-3 py-2">
                <div className="flex rounded-lg border border-line p-0.5 text-xs">
                  {(["preview", "code"] as const).map((t) => (
                    <button key={t} onClick={() => setTab(t)} className={`rounded-md px-2.5 py-1 ${tab === t ? "bg-accent text-accent-ink" : "text-muted"}`}>
                      {t === "preview" ? "Visualizar" : "Código"}
                    </button>
                  ))}
                </div>
                {url && (
                  <a href={url} target="_blank" rel="noopener noreferrer" className="flex items-center gap-1 truncate font-mono text-xs text-accent hover:underline">
                    {url.replace(/^https?:\/\//, "")} <Icon name="external" className="h-3 w-3" />
                  </a>
                )}
                <span className="ml-auto flex flex-wrap gap-1.5">
                  <Button size="sm" variant="ghost" onClick={() => setAccess(true)}>Acesso: {ACESSO_LABEL[site.acesso]}</Button>
                  <Button size="sm" variant="ghost" disabled={busy || !site.github} title={site.github ? "" : "Configure GITHUB_TOKEN e GITHUB_REPO"}
                    onClick={() => { const m = prompt("Resumo da mudança (opcional):") ?? ""; run(async () => { const r = await api<{ sha: string }>(`sites/${slug}/versao`, { method: "POST", body: JSON.stringify({ mensagem: m }) }); await loadSites(); setMsg({ kind: "ok", text: `Versão salva no GitHub (${r.sha.slice(0, 7)}).` }); }); }}>
                    Salvar versão
                  </Button>
                  <Button size="sm" variant="danger" disabled={busy}
                    onClick={() => prompt(`Para apagar, digite o nome do site (${site.slug}):`) === site.slug && run(async () => { await api(`sites/${slug}`, { method: "DELETE" }); await loadSites(); }, "Site apagado.")}>
                    Apagar
                  </Button>
                </span>
              </div>
              {site.ultimoCommit && <p className="border-b border-line px-3 py-1 text-[11px] text-faint">Última versão no GitHub: {site.ultimoCommit.slice(0, 7)} · {fmt(site.sincronizadoEm)}</p>}

              {tab === "preview" ? (
                url ? (
                  <iframe key={previewKey} src={url} title={`Pré-visualização de ${site.slug}`} className="min-h-0 w-full flex-1 rounded-b-xl bg-white" sandbox="allow-scripts allow-same-origin allow-forms allow-popups allow-top-navigation-by-user-activation" />
                ) : (
                  <div className="p-4"><Empty>Defina SITES_DOMAIN para visualizar os sites.</Empty></div>
                )
              ) : file ? (
                <>
                  <div className="flex items-center gap-2 border-b border-line px-3 py-1.5">
                    <span className="font-mono text-xs text-muted">{file.path}</span>
                    <Button size="sm" variant="ghost" className="ml-auto" onClick={() => setHistory(true)}>Versões</Button>
                    <Button size="sm" disabled={busy || draft === file.content} onClick={saveFile}>Salvar</Button>
                  </div>
                  <textarea
                    value={draft}
                    onChange={(e) => setDraft(e.target.value)}
                    onKeyDown={(e) => { if ((e.ctrlKey || e.metaKey) && e.key === "s") { e.preventDefault(); saveFile(); } }}
                    spellCheck={false}
                    className="thin-scroll min-h-0 flex-1 resize-none bg-transparent p-3 font-mono text-[12.5px] leading-relaxed outline-none"
                  />
                </>
              ) : (
                <div className="p-4"><Empty>Escolha um arquivo para editar.</Empty></div>
              )}
            </section>
          )}
        </div>
      )}

      {creating && (
        <CreateSite onClose={() => setCreating(false)} onCreated={async (s) => { setCreating(false); await loadSites(); setSlug(s); setMsg({ kind: "ok", text: "Site criado com acesso “Só eu”. Mude em Acesso quando quiser publicar." }); }} />
      )}
      {history && site && file && (
        <VersionsModal slug={site.slug} path={file.path} dirty={draft !== file.content} onClose={() => setHistory(false)}
          onRestored={async (f) => { setHistory(false); setFile(f); setDraft(f.content); setPreviewKey((k) => k + 1); await loadFiles(); setMsg({ kind: "ok", text: "Versão restaurada. O conteúdo de antes ficou guardado nas versões." }); }} />
      )}
      {access && site && (
        <AccessModal site={site} onClose={() => setAccess(false)} onSaved={async () => { setAccess(false); await loadSites(); setPreviewKey((k) => k + 1); }} />
      )}
    </div>
  );
}

function CreateSite({ onClose, onCreated }: { onClose: () => void; onCreated: (slug: string) => void }) {
  const { sitesBase } = useWorkspace();
  const [slug, setSlug] = useState("");
  const [titulo, setTitulo] = useState("");
  const { busy, msg, run } = useAction();
  return (
    <Modal title="Novo site" onClose={onClose}>
      <form className="space-y-3" onSubmit={(e) => { e.preventDefault(); run(async () => { const s = await api<Site>("sites", { method: "POST", body: JSON.stringify({ slug, titulo }) }); onCreated(s.slug); }); }}>
        <Field label="Nome (subdomínio)" hint={sitesBase.domain ? `Fica em ${slug || "nome"}.${sitesBase.domain}` : undefined}>
          <input required pattern="[a-z0-9]([a-z0-9-]{0,38}[a-z0-9])?" maxLength={40} value={slug} onChange={(e) => setSlug(e.target.value.toLowerCase())} placeholder="site-vendas" className={inputCls} />
        </Field>
        <Field label="Título"><input maxLength={120} value={titulo} onChange={(e) => setTitulo(e.target.value)} className={inputCls} /></Field>
        <Notice msg={msg} />
        <div className="flex justify-end gap-2"><Button type="button" variant="ghost" onClick={onClose}>Cancelar</Button><Button type="submit" disabled={busy}>Criar</Button></div>
      </form>
    </Modal>
  );
}

function AccessModal({ site, onClose, onSaved }: { site: Site; onClose: () => void; onSaved: () => void }) {
  const [acesso, setAcesso] = useState<Acesso>(site.acesso);
  const [senha, setSenha] = useState("");
  const { busy, msg, run } = useAction();
  const opts: { v: Acesso; title: string; desc: string }[] = [
    { v: "login", title: "Só eu", desc: "Precisa estar logado no painel. Padrão de site novo." },
    { v: "senha", title: "Com senha", desc: "Quem tiver a senha entra. Bom para mostrar protótipos." },
    { v: "publico", title: "Público", desc: "Qualquer pessoa com o endereço. Para landing pages." },
  ];
  return (
    <Modal title={`Acesso · ${site.slug}`} onClose={onClose}>
      <form className="space-y-3" onSubmit={(e) => { e.preventDefault(); run(async () => { await api(`sites/${site.slug}/acesso`, { method: "PUT", body: JSON.stringify({ acesso, senha: acesso === "senha" ? senha : null }) }); onSaved(); }); }}>
        <div className="space-y-2" role="radiogroup">
          {opts.map((o) => (
            <label key={o.v} className={`flex cursor-pointer gap-3 rounded-lg border p-3 ${acesso === o.v ? "border-accent bg-accent-soft" : "border-line"}`}>
              <input type="radio" name="acesso" checked={acesso === o.v} onChange={() => setAcesso(o.v)} className="mt-1 accent-[var(--color-accent)]" />
              <span><span className="block text-sm font-medium">{o.title}</span><span className="text-xs text-muted">{o.desc}</span></span>
            </label>
          ))}
        </div>
        {acesso === "senha" && (
          <Field label={site.acesso === "senha" ? "Nova senha" : "Senha"} hint="De 8 a 200 caracteres. Trocar a senha desconecta quem já entrou.">
            <input type="password" required minLength={8} maxLength={200} value={senha} onChange={(e) => setSenha(e.target.value)} autoComplete="new-password" className={inputCls} />
          </Field>
        )}
        <p className="text-[11px] text-faint">Mudar o acesso desconecta todos os visitantes atuais. O agente não muda o acesso: só você, aqui.</p>
        <Notice msg={msg} />
        <div className="flex justify-end gap-2"><Button type="button" variant="ghost" onClick={onClose}>Cancelar</Button><Button type="submit" disabled={busy}>Salvar</Button></div>
      </form>
    </Modal>
  );
}

function VersionsModal({ slug, path, dirty, onClose, onRestored }: {
  slug: string; path: string; dirty: boolean; onClose: () => void; onRestored: (f: { path: string; content: string }) => void;
}) {
  const [versions, setVersions] = useState<SiteFileVersion[] | null>(null);
  const { busy, msg, setMsg, run } = useAction();

  useEffect(() => {
    api<SiteFileVersion[]>(`sites/${slug}/file/versoes?path=${encodeURIComponent(path)}`)
      .then(setVersions)
      .catch((e: Error) => setMsg({ kind: "err", text: e.message }));
  }, [slug, path, setMsg]);

  function restore(v: SiteFileVersion) {
    const aviso = dirty ? " A edição que você não salvou será perdida." : "";
    if (!confirm(`Restaurar ${path} para a versão substituída em ${fmt(v.createdAt, true)}?${aviso}`)) return;
    run(async () => {
      onRestored(await api<{ path: string; content: string }>(`sites/${slug}/file/restaurar`, { method: "POST", body: JSON.stringify({ path, versao: v.id }) }));
    });
  }

  return (
    <Modal title={`Versões · ${path}`} onClose={onClose}>
      <div className="space-y-3">
        <p className="text-xs text-muted">O conteúdo que o arquivo tinha antes de cada mudança (até 20).</p>
        <Notice msg={msg} />
        {versions && (versions.length === 0 ? (
          <Empty>Nenhuma versão anterior.</Empty>
        ) : (
          <ul className="thin-scroll max-h-80 space-y-1 overflow-auto">
            {versions.map((v) => (
              <li key={v.id} className="flex items-center gap-2 rounded-lg border border-line px-3 py-1.5 text-xs">
                <span>Substituída em {fmt(v.createdAt, true)}</span>
                <span className="text-faint">{v.size.toLocaleString("pt-BR")} caracteres</span>
                <Button size="sm" variant="outline" className="ml-auto" disabled={busy} onClick={() => restore(v)}>Restaurar</Button>
              </li>
            ))}
          </ul>
        ))}
      </div>
    </Modal>
  );
}
