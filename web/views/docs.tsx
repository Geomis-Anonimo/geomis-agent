"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { api, fmt, type DocEntry, type DocFile, type DocHit } from "@/lib/api";
import { Markdown, resolveDocLink } from "@/lib/markdown";
import { loadLocal, OPEN_DOC_EVENT, saveLocal, useShareContext, type OpenDocDetail } from "@/lib/workspace";
import { Button, Empty, Notice, inputCls, useAction } from "@/components/ui";
import { Icon } from "@/components/icons";

type Node = { name: string; path: string; folder: boolean; children: Node[] };

const TEXT_EXT = /\.(md|markdown|txt|json|ya?ml|csv|sql|xml|html|css|js|ts|java|py|sh|properties|log)$/i;

function buildTree(entries: DocEntry[]): Node[] {
  const root: Node = { name: "", path: "", folder: true, children: [] };
  const index = new Map<string, Node>([["", root]]);
  for (const e of entries) {
    const parent = index.get(e.path.includes("/") ? e.path.slice(0, e.path.lastIndexOf("/")) : "") ?? root;
    const node: Node = { name: e.path.split("/").pop()!, path: e.path, folder: e.folder, children: [] };
    parent.children.push(node);
    if (e.folder) index.set(e.path, node);
  }
  const sort = (n: Node) => { n.children.sort((a, b) => (a.folder === b.folder ? a.name.localeCompare(b.name) : a.folder ? -1 : 1)); n.children.forEach(sort); };
  sort(root);
  return root.children;
}

/** Nenhum arquivo aberto: o chat recebe a lista de caminhos (o agente lê o conteúdo com ler_doc). */
function docList(entries: DocEntry[]): string {
  const files = entries.filter((e) => !e.folder).map((e) => e.path);
  if (files.length === 0) return "Nenhum documento.";
  let out = `${files.length} documentos (nenhum aberto). Caminhos:\n`;
  for (const [i, p] of files.entries()) {
    if (out.length + p.length > 5400) { out += `… e mais ${files.length - i}.`; break; }
    out += `${p}\n`;
  }
  return out.trim();
}

export function DocsView() {
  const [entries, setEntries] = useState<DocEntry[]>([]);
  const [open, setOpen] = useState<Set<string>>(() => new Set(loadLocal<string[]>("geomis_docs_open", [])));
  const [current, setCurrent] = useState<DocFile | null>(null);
  const [editing, setEditing] = useState(false);
  const [draft, setDraft] = useState("");
  const [query, setQuery] = useState("");
  const [hits, setHits] = useState<DocHit[] | null>(null);
  const [showTree, setShowTree] = useState(true);
  const fileInput = useRef<HTMLInputElement>(null);
  const rootRef = useRef<HTMLDivElement>(null);
  const { busy, msg, setMsg, run } = useAction();

  const loadTree = useCallback(() => api<DocEntry[]>("docs/tree").then(setEntries), []);
  useEffect(() => { loadTree().catch((e: Error) => setMsg({ kind: "err", text: e.message })); }, [loadTree, setMsg]);
  useEffect(() => { saveLocal("geomis_docs_open", [...open]); }, [open]);

  // Link clicado em outro painel (ex.: tarefa): o primeiro painel de Documentos aberto atende
  const openRef = useRef<(path: string) => Promise<void>>(async () => {});
  useEffect(() => {
    const onOpen = (e: Event) => {
      const d = (e as CustomEvent<OpenDocDetail>).detail;
      if (d.handled) return;
      d.handled = true;
      openRef.current(d.path).catch(() => {});
    };
    window.addEventListener(OPEN_DOC_EVENT, onOpen);
    return () => window.removeEventListener(OPEN_DOC_EVENT, onOpen);
  }, []);
  // Página /docs?path=…: abre o arquivo pedido
  useEffect(() => {
    const p = new URLSearchParams(window.location.search).get("path");
    if (p) openRef.current(p).catch(() => {});
  }, []);

  const tree = useMemo(() => buildTree(entries), [entries]);

  useShareContext(
    current ? `Documento · ${current.path}` : "Documentos",
    current ? `Arquivo aberto: ${current.path}\n\n${(editing ? draft : current.content).slice(0, 5500)}` : docList(entries),
  );

  async function openFile(path: string) {
    if (editing && current && draft !== current.content && !confirm("Descartar a edição não salva?")) return;
    await run(async () => {
      const f = await api<DocFile>(`docs/file?path=${encodeURIComponent(path)}`);
      setCurrent(f);
      setEditing(false);
      setDraft(f.content);
      const parts = path.split("/");
      setOpen((o) => { const n = new Set(o); for (let i = 1; i < parts.length; i++) n.add(parts.slice(0, i).join("/")); return n; });
      if ((rootRef.current?.clientWidth ?? 9999) < 672) setShowTree(false); // painel estreito: mostra só o documento
    });
  }

  openRef.current = openFile;

  async function save() {
    if (!current) return;
    await run(async () => {
      const f = await api<DocFile>("docs/file", { method: "PUT", body: JSON.stringify({ path: current.path, content: draft }) });
      setCurrent(f);
      setEditing(false);
      await loadTree();
    }, "Salvo.");
  }

  /** Confere o caminho contra o padrão de pastas (README.md da raiz de Documentos). Fora do padrão: pergunta se cria assim mesmo. */
  async function segueOPadrao(path: string, folder: boolean): Promise<boolean> {
    try {
      const { avisos } = await api<{ avisos: string[] }>("docs/check", { method: "POST", body: JSON.stringify({ path, folder }) });
      if (avisos.length === 0) return true;
      return confirm(`Fora do padrão de pastas (README.md da raiz de Documentos):\n\n• ${avisos.join("\n• ")}\n\nCriar assim mesmo?`);
    } catch {
      return true; // sem a checagem, não trava a criação
    }
  }

  async function newItem(folder: boolean) {
    const base = current ? current.path.split("/").slice(0, -1).join("/") : "";
    const name = prompt(folder ? "Nome da pasta (caminho completo):" : "Caminho do novo arquivo:", base ? `${base}/${folder ? "" : "novo.md"}` : folder ? "" : "novo.md")?.trim();
    if (!name) return;
    if (!(await segueOPadrao(name, folder))) return;
    await run(async () => {
      if (folder) await api("docs/folder", { method: "POST", body: JSON.stringify({ path: name }) });
      else {
        await api("docs/file", { method: "PUT", body: JSON.stringify({ path: name, content: `# ${name.split("/").pop()?.replace(/\.md$/, "")}\n` }) });
      }
      await loadTree();
      if (!folder) { await openFile(name); setEditing(true); }
    });
  }

  async function rename(path: string) {
    const to = prompt("Novo caminho:", path)?.trim();
    if (!to || to === path) return;
    if (!(await segueOPadrao(to, entries.find((e) => e.path === path)?.folder ?? false))) return;
    await run(async () => {
      await api("docs/move", { method: "POST", body: JSON.stringify({ from: path, to }) });
      await loadTree();
      if (current && (current.path === path || current.path.startsWith(path + "/"))) await openFile(to + current.path.slice(path.length));
    }, "Movido.");
  }

  async function remove(path: string, folder: boolean) {
    if (!confirm(folder ? `Apagar a pasta ${path} e tudo dentro dela?` : `Apagar ${path}?`)) return;
    await run(async () => {
      await api("docs/delete", { method: "POST", body: JSON.stringify({ path }) });
      if (current && (current.path === path || current.path.startsWith(path + "/"))) setCurrent(null);
      await loadTree();
    }, "Apagado.");
  }

  async function search(e: React.FormEvent) {
    e.preventDefault();
    if (query.trim().length < 2) { setHits(null); return; }
    await run(async () => setHits(await api<DocHit[]>(`docs/search?q=${encodeURIComponent(query.trim())}`)));
  }

  /** Importa uma pasta do computador (só arquivos de texto), em lotes. */
  async function importFolder(files: FileList | null) {
    if (!files || files.length === 0) return;
    const list = [...files].filter((f) => TEXT_EXT.test(f.name) && f.size <= 1_000_000 && !/(^|\/)(\.git|node_modules)\//.test(f.webkitRelativePath));
    if (list.length === 0) { setMsg({ kind: "err", text: "Nenhum arquivo de texto na pasta." }); return; }
    if (!confirm(`Importar ${list.length} arquivos? Arquivos com o mesmo caminho serão substituídos.`)) return;
    await run(async () => {
      let created = 0, updated = 0;
      const skipped: string[] = [];
      for (let i = 0; i < list.length;) {
        const batch: { path: string; content: string }[] = [];
        let size = 0;
        while (i < list.length && batch.length < 100 && size < 1_500_000) {
          const f = list[i++];
          const content = await f.text();
          size += content.length;
          // tira a pasta raiz escolhida: "docs/guardian/x.md" -> "guardian/x.md"
          batch.push({ path: f.webkitRelativePath.split("/").slice(1).join("/") || f.name, content });
        }
        const r = await api<{ created: number; updated: number; skipped: string[] }>("docs/import", { method: "POST", body: JSON.stringify({ files: batch }) });
        created += r.created; updated += r.updated; skipped.push(...r.skipped);
      }
      await loadTree();
      setMsg({ kind: skipped.length ? "err" : "ok", text: `Importados: ${created} novos, ${updated} atualizados.${skipped.length ? `\nIgnorados (${skipped.length}): ${skipped.slice(0, 5).join("; ")}` : ""}` });
    });
    if (fileInput.current) fileInput.current.value = "";
  }

  function TreeRows({ nodes, depth }: { nodes: Node[]; depth: number }) {
    return (
      <>
        {nodes.map((n) => {
          const isOpen = open.has(n.path);
          const active = current?.path === n.path;
          return (
            <div key={n.path}>
              <div
                className={`group flex cursor-pointer items-center gap-1 rounded-md py-1 pr-1 text-[13px] ${active ? "bg-accent-soft text-accent" : "hover:bg-raised"}`}
                style={{ paddingLeft: 6 + depth * 12 }}
                onClick={() => n.folder ? setOpen((o) => { const s = new Set(o); if (isOpen) s.delete(n.path); else s.add(n.path); return s; }) : openFile(n.path)}
              >
                {n.folder ? <Icon name="chevron" className={`h-3 w-3 shrink-0 text-faint transition ${isOpen ? "rotate-90" : ""}`} /> : <span className="w-3 shrink-0" />}
                <Icon name={n.folder ? "folder" : "file"} className={`h-3.5 w-3.5 shrink-0 ${n.folder ? "text-accent" : "text-faint"}`} />
                <span className="truncate">{n.name}</span>
                <span className="ml-auto hidden shrink-0 gap-0.5 group-hover:flex">
                  <button onClick={(e) => { e.stopPropagation(); rename(n.path); }} className="rounded p-0.5 text-faint hover:text-ink" aria-label="Renomear"><Icon name="edit" className="h-3 w-3" /></button>
                  <button onClick={(e) => { e.stopPropagation(); remove(n.path, n.folder); }} className="rounded p-0.5 text-faint hover:text-danger" aria-label="Apagar"><Icon name="trash" className="h-3 w-3" /></button>
                </span>
              </div>
              {n.folder && isOpen && <TreeRows nodes={n.children} depth={depth + 1} />}
            </div>
          );
        })}
      </>
    );
  }

  return (
    <div ref={rootRef} className="@container h-full min-h-0">
    <div className="flex h-full min-h-0 flex-col gap-3 @2xl:flex-row">
      <aside className={`${showTree ? "flex" : "hidden"} min-h-0 w-full flex-1 flex-col rounded-xl border border-line bg-panel @2xl:flex @2xl:w-60 @2xl:flex-none`}>
        <div className="flex items-center gap-1 border-b border-line px-2 py-1.5">
          <span className="mr-auto text-xs font-semibold uppercase tracking-wide text-muted">Documentos</span>
          <button onClick={() => newItem(false)} className="rounded p-1 text-muted hover:bg-raised hover:text-ink" title="Novo arquivo"><Icon name="file" className="h-3.5 w-3.5" /></button>
          <button onClick={() => newItem(true)} className="rounded p-1 text-muted hover:bg-raised hover:text-ink" title="Nova pasta"><Icon name="folder" className="h-3.5 w-3.5" /></button>
          <button onClick={() => fileInput.current?.click()} className="rounded p-1 text-muted hover:bg-raised hover:text-ink" title="Importar pasta do computador"><Icon name="plus" className="h-3.5 w-3.5" /></button>
          <input
            ref={fileInput}
            type="file"
            className="hidden"
            onChange={(e) => importFolder(e.target.files)}
            {...({ webkitdirectory: "", directory: "" } as Record<string, string>)}
          />
        </div>
        <form onSubmit={search} className="border-b border-line p-2">
          <div className="relative">
            <Icon name="search" className="absolute left-2 top-2 h-3.5 w-3.5 text-faint" />
            <input value={query} onChange={(e) => { setQuery(e.target.value); if (!e.target.value) setHits(null); }} placeholder="Buscar nos docs" maxLength={100} className={`${inputCls} py-1.5 pl-7 text-xs`} />
          </div>
        </form>
        <div className="thin-scroll min-h-0 flex-1 overflow-y-auto p-1">
          {hits ? (
            hits.length === 0 ? <p className="p-3 text-xs text-faint">Nada encontrado.</p> : hits.map((h) => (
              <button key={h.path} onClick={() => openFile(h.path)} className="block w-full rounded-md px-2 py-1.5 text-left hover:bg-raised">
                <span className="block truncate text-xs font-medium">{h.path}</span>
                <span className="line-clamp-2 text-[11px] text-faint">{h.snippet}</span>
              </button>
            ))
          ) : entries.length === 0 ? (
            <p className="p-3 text-xs text-faint">Vazio. Use “+” para importar sua pasta de docs.</p>
          ) : <TreeRows nodes={tree} depth={0} />}
        </div>
      </aside>

      <section className={`${showTree ? "hidden" : "flex"} min-h-0 min-w-0 flex-1 flex-col rounded-xl border border-line bg-panel @2xl:flex`}>
        {current ? (
          <>
            <div className="flex items-center gap-2 border-b border-line px-3 py-2">
              <button className="text-xs text-accent @2xl:hidden" onClick={() => setShowTree(true)}>‹ Arquivos</button>
              <span className="truncate font-mono text-xs text-muted" title={current.path}>{current.path}</span>
              <span className="hidden text-[11px] text-faint sm:inline">· {fmt(current.updatedAt)}</span>
              <span className="ml-auto flex gap-1.5">
                {editing ? (
                  <>
                    <Button size="sm" variant="ghost" onClick={() => { setEditing(false); setDraft(current.content); }}>Cancelar</Button>
                    <Button size="sm" disabled={busy || draft === current.content} onClick={save}>Salvar</Button>
                  </>
                ) : (
                  <Button size="sm" variant="outline" onClick={() => setEditing(true)}><Icon name="edit" className="h-3.5 w-3.5" /> Editar</Button>
                )}
              </span>
            </div>
            <div className="px-3 pt-2"><Notice msg={msg} onClose={() => setMsg(null)} /></div>
            {editing ? (
              <textarea
                value={draft}
                onChange={(e) => setDraft(e.target.value)}
                onKeyDown={(e) => { if ((e.ctrlKey || e.metaKey) && e.key === "s") { e.preventDefault(); save(); } }}
                spellCheck={false}
                className="thin-scroll min-h-0 flex-1 resize-none bg-transparent p-4 font-mono text-[13px] leading-relaxed outline-none"
              />
            ) : (
              <div className="thin-scroll min-h-0 flex-1 overflow-y-auto px-5 py-4">
                {/\.(md|markdown)$/i.test(current.path)
                  ? <Markdown source={current.content} onLink={(href) => openFile(resolveDocLink(current.path, href))} />
                  : <pre className="whitespace-pre-wrap font-mono text-[13px]">{current.content}</pre>}
              </div>
            )}
          </>
        ) : (
          <div className="flex flex-1 items-center justify-center p-6">
            <div className="max-w-sm space-y-3 text-center">
              <Notice msg={msg} onClose={() => setMsg(null)} />
              <Empty>Escolha um documento na árvore. Para trazer sua pasta <code>docs</code>, use “+” (importar pasta).</Empty>
              <button className="text-xs text-accent @2xl:hidden" onClick={() => setShowTree(true)}>Ver arquivos</button>
            </div>
          </div>
        )}
      </section>
    </div>
    </div>
  );
}
