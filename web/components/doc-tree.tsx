"use client";

import { useEffect, useMemo, useRef, useState } from "react";
import { createPortal } from "react-dom";
import type { DocEntry } from "@/lib/api";
import { Icon } from "@/components/icons";

/**
 * Árvore de Documentos no estilo do explorador do VS Code (REGRAS.md 15.1, "Explorador"):
 * seleção, botões no topo, nome digitado na própria árvore, menu do botão direito, atalhos
 * (F2, Delete, setas) e arrastar para mover. Quem fala com o backend é a tela (views/docs.tsx).
 */

/** Área reservada "Sistema" (documentação do agente, REGRAS.md 15.3): travada na tela e na API; só o agente escreve. */
export const AREA_TRAVADA = "Sistema";
export function travado(path: string | null | undefined): boolean {
  return !!path && path.split("/")[0].trim().toLowerCase() === AREA_TRAVADA.toLowerCase();
}
const MSG_TRAVADA = "Esta área é mantida pelo agente: peça a ele no chat para mudar a documentação.";

export type DocNode = { name: string; path: string; folder: boolean; children: DocNode[] };

export function buildTree(entries: DocEntry[]): DocNode[] {
  const root: DocNode = { name: "", path: "", folder: true, children: [] };
  const index = new Map<string, DocNode>([["", root]]);
  for (const e of entries) {
    const parent = index.get(parentOf(e.path)) ?? root;
    const node: DocNode = { name: e.path.split("/").pop()!, path: e.path, folder: e.folder, children: [] };
    parent.children.push(node);
    if (e.folder) index.set(e.path, node);
  }
  const sort = (n: DocNode) => { n.children.sort((a, b) => (a.folder === b.folder ? a.name.localeCompare(b.name) : a.folder ? -1 : 1)); n.children.forEach(sort); };
  sort(root);
  return root.children;
}

function parentOf(path: string): string {
  return path.includes("/") ? path.slice(0, path.lastIndexOf("/")) : "";
}

function join(parent: string, name: string): string {
  return parent ? `${parent}/${name}` : name;
}

function ancestorsOf(path: string): string[] {
  const parts = path.split("/");
  const out: string[] = [];
  for (let i = 1; i < parts.length; i++) out.push(parts.slice(0, i).join("/"));
  return out;
}

// Igual a DocPaths.TEXT_EXT no backend (sem ".env": costuma guardar segredos).
export const TEXT_EXT = /\.(md|markdown|txt|log|csv|tsv|vtt|srt|jsonc?|ya?ml|toml|ini|conf|cfg|properties|xml|svg|html?|vue|css|scss|sass|less|[mc]?js|jsx|tsx?|java|kts?|gradle|groovy|scala|cs|go|rs|c|h|cpp|hpp|cc|swift|dart|php|py|rb|lua|r|sh|bash|zsh|ps1|bat|cmd|sql|graphql|gql|proto|tf|diff|patch|gitignore|editorconfig|env\.example)$|^(readme|license|dockerfile)$/i;

const MAX_DEPTH = 12;
/** Nomes que o padrão de pastas aceita como estão (maiúsculas). */
const NOMES_LIVRES = new Set(["README.md", "INDEX.md", "CLAUDE.md", "LICENSE", "Dockerfile"]);

/** Versão no padrão de nomes: minúsculas, sem acento, sem espaço, com hífens (a extensão fica). */
export function normalizarNome(seg: string, arquivo: boolean): string {
  if (NOMES_LIVRES.has(seg) || seg.startsWith(".")) return seg;
  let base = seg;
  let ext = "";
  const dot = arquivo ? seg.lastIndexOf(".") : -1;
  if (dot > 0) { base = seg.slice(0, dot); ext = seg.slice(dot).toLowerCase(); }
  const n = base.normalize("NFD").replace(/[̀-ͯ]/g, "").toLowerCase()
    .replace(/[^a-z0-9_-]+/g, "-").replace(/-{2,}/g, "-").replace(/^-|-$/g, "");
  return (n || base) + ext;
}

type Edit = { kind: "file" | "folder"; parent: string } | { kind: "rename"; path: string; folder: boolean } | null;
type Check = { error?: string; hint?: string; final?: string; same?: boolean };
type Menu = { x: number; y: number; path: string | null };

export function DocTree({ entries, open, setOpen, activePath, busy, onOpenFile, onCreate, onRename, onDelete, onRefresh, onError }: {
  entries: DocEntry[];
  open: Set<string>;
  setOpen: (fn: (o: Set<string>) => Set<string>) => void;
  activePath: string | null;
  busy: boolean;
  onOpenFile: (path: string) => void;
  onCreate: (path: string, folder: boolean) => Promise<boolean>;
  onRename: (from: string, to: string, folder: boolean) => Promise<boolean>;
  onDelete: (path: string, folder: boolean) => Promise<boolean>;
  onRefresh: () => void;
  onError: (text: string) => void;
}) {
  const [selected, setSelected] = useState<string | null>(null);
  const [edit, setEdit] = useState<Edit>(null);
  const [menu, setMenu] = useState<Menu | null>(null);
  const [dragOver, setDragOver] = useState<string | null>(null); // pasta ("" = raiz) sob o arrasto
  const dragging = useRef<string | null>(null);
  const boxRef = useRef<HTMLDivElement>(null);

  const tree = useMemo(() => buildTree(entries), [entries]);
  const byPath = useMemo(() => new Map(entries.map((e) => [e.path, e])), [entries]);
  const rows = useMemo(() => {
    const out: { node: DocNode; depth: number }[] = [];
    const walk = (nodes: DocNode[], depth: number) => {
      for (const n of nodes) {
        out.push({ node: n, depth });
        if (n.folder && open.has(n.path)) walk(n.children, depth + 1);
      }
    };
    walk(tree, 0);
    return out;
  }, [tree, open]);

  // Documento aberto por outro caminho (link de tarefa, busca…): fica selecionado
  useEffect(() => { if (activePath) setSelected(activePath); }, [activePath]);

  // Selecionado visível ao mudar
  useEffect(() => {
    if (!selected) return;
    for (const el of boxRef.current?.querySelectorAll<HTMLElement>("[data-path]") ?? []) {
      if (el.dataset.path === selected) { el.scrollIntoView({ block: "nearest" }); break; }
    }
  }, [selected, rows.length]);

  // Menu fecha com clique fora, Esc ou rolagem
  useEffect(() => {
    if (!menu) return;
    const close = () => setMenu(null);
    const key = (e: KeyboardEvent) => { if (e.key === "Escape") close(); };
    window.addEventListener("click", close);
    window.addEventListener("keydown", key);
    window.addEventListener("resize", close);
    return () => { window.removeEventListener("click", close); window.removeEventListener("keydown", key); window.removeEventListener("resize", close); };
  }, [menu]);

  /** Pasta de destino de "novo": a selecionada; se for arquivo, a pasta dele; sem seleção, a raiz. */
  function targetFolder(path: string | null = selected): string {
    if (!path) return "";
    return byPath.get(path)?.folder ? path : parentOf(path);
  }

  function startCreate(kind: "file" | "folder", base: string | null = selected) {
    const parent = targetFolder(base);
    setMenu(null);
    if (travado(parent)) { onError(MSG_TRAVADA); return; }
    setOpen((o) => { const n = new Set(o); if (parent) { n.add(parent); ancestorsOf(parent).forEach((a) => n.add(a)); } return n; });
    setEdit({ kind, parent });
  }

  function startRename(path: string | null = selected) {
    const e = path ? byPath.get(path) : null;
    setMenu(null);
    if (!e) return;
    if (travado(e.path)) { onError(MSG_TRAVADA); return; }
    setEdit({ kind: "rename", path: e.path, folder: e.folder });
  }

  async function remove(path: string | null = selected) {
    const e = path ? byPath.get(path) : null;
    setMenu(null);
    if (!e) return;
    if (travado(e.path)) { onError(MSG_TRAVADA); return; }
    const dentro = entries.filter((x) => x.path.startsWith(e.path + "/")).length;
    const texto = e.folder
      ? `Apagar a pasta ${e.path}${dentro ? ` e os ${dentro} ${dentro === 1 ? "item" : "itens"} dentro dela` : " (vazia)"}?`
      : `Apagar ${e.path}?`;
    if (!confirm(texto)) return;
    if (await onDelete(e.path, e.folder)) setSelected(null);
  }

  async function copyPath(path: string | null) {
    setMenu(null);
    if (!path) return;
    try { await navigator.clipboard.writeText(path); } catch { onError("Não foi possível copiar o caminho."); }
  }

  function collapseAll() {
    setOpen(() => new Set());
    if (selected && byPath.get(selected) && selected.includes("/")) setSelected(ancestorsOf(selected)[0]);
  }

  /** Valida o nome digitado e devolve o caminho final (com as pastas intermediárias que faltam). */
  function check(raw: string, e: NonNullable<Edit>): Check {
    const renomeando = e.kind === "rename";
    const parent = renomeando ? parentOf(e.path) : e.parent;
    const ehPasta = renomeando ? e.folder : e.kind === "folder";
    const name = raw.trim().replace(/\\/g, "/").replace(/\/{2,}/g, "/").replace(/^\/+|\/+$/g, "");
    if (!name) return { error: "Informe um nome." };
    const segs = name.split("/");
    if (segs.some((s) => s === "." || s === "..")) return { error: "Nome inválido: “.” e “..” não são aceitos." };
    if (segs.some((s) => /[\\:*?"<>|\u0000-\u001f]/.test(s))) return { error: "Caracteres inválidos: \\ : * ? \" < > |" };
    if (segs.some((s) => s.length > 120)) return { error: "Nome muito longo (até 120 caracteres)." };
    if (segs.some((s) => /[ .]$/.test(s))) return { error: "O nome não pode terminar com espaço ou ponto." };
    if (!ehPasta) {
      const last = segs[segs.length - 1];
      if (!renomeando && !/\./.test(last) && !/^(readme|license|dockerfile)$/i.test(last)) segs[segs.length - 1] = `${last}.md`; // sem extensão: .md
      if (!TEXT_EXT.test(segs[segs.length - 1])) return { error: "Só arquivos de texto (.md, .txt, .json, .yaml…)." };
    }
    const final = join(parent, segs.join("/"));
    if (travado(final)) return { error: "O nome “Sistema” é reservado: a área é mantida pelo agente." };
    if (final.split("/").length > MAX_DEPTH) return { error: `Pasta profunda demais (até ${MAX_DEPTH} níveis).` };
    if (renomeando) {
      if (final === e.path) return { same: true };
      if (final.startsWith(e.path + "/")) return { error: "Não dá para mover uma pasta para dentro dela mesma." };
    }
    for (const a of ancestorsOf(final)) {
      if (byPath.get(a) && !byPath.get(a)!.folder) return { error: `“${a.split("/").pop()}” é um arquivo, não uma pasta.` };
    }
    if (byPath.has(final)) return { error: `Já existe um item chamado “${final.split("/").pop()}” em ${parent || "Documentos"}.` };

    // Padrão de nomes: só sugere, não bloqueia. A primeira parte (empresa) é livre.
    const recuo = parent ? parent.split("/").length : 0;
    const norm = segs.map((s, i) => (recuo + i === 0 ? s : normalizarNome(s, !ehPasta && i === segs.length - 1)));
    const sugestao = norm.join("/");
    return { final, hint: sugestao !== segs.join("/") ? sugestao : undefined };
  }

  async function submit(raw: string, e: NonNullable<Edit>): Promise<boolean> {
    const c = check(raw, e);
    if (c.same) { setEdit(null); return true; }
    if (c.error || !c.final) return false;
    const ok = e.kind === "rename" ? await onRename(e.path, c.final, e.folder) : await onCreate(c.final, e.kind === "folder");
    if (!ok) return false;
    setEdit(null);
    if (e.kind === "rename") {
      const de = e.path;
      const remap = (p: string) => (p === de || p.startsWith(de + "/") ? c.final + p.slice(de.length) : p);
      setOpen((o) => new Set([...o].map(remap)));
      setSelected((s) => (s ? remap(s) : s));
    } else {
      setOpen((o) => { const n = new Set(o); ancestorsOf(c.final!).forEach((a) => n.add(a)); return n; });
      setSelected(c.final);
    }
    boxRef.current?.focus();
    return true;
  }

  async function move(from: string, destino: string) {
    const e = byPath.get(from);
    if (!e) return;
    if (travado(from) || travado(destino)) { onError(MSG_TRAVADA); return; }
    const to = join(destino, from.split("/").pop()!);
    if (to === from || parentOf(from) === destino) return;
    if (to.startsWith(from + "/")) { onError("Não dá para mover uma pasta para dentro dela mesma."); return; }
    if (byPath.has(to)) { onError(`Já existe um item chamado “${to.split("/").pop()}” em ${destino || "Documentos"}.`); return; }
    if (to.split("/").length > MAX_DEPTH) { onError("Pasta profunda demais."); return; }
    if (!(await onRename(from, to, e.folder))) return;
    const remap = (p: string) => (p === from || p.startsWith(from + "/") ? to + p.slice(from.length) : p);
    setOpen((o) => { const n = new Set([...o].map(remap)); ancestorsOf(to).forEach((a) => n.add(a)); return n; });
    setSelected(to);
  }

  function onKeyDown(e: React.KeyboardEvent) {
    if (edit || (e.target as HTMLElement).tagName === "INPUT") return;
    const i = rows.findIndex((r) => r.node.path === selected);
    const cur = i >= 0 ? rows[i].node : null;
    const go = (idx: number) => { const r = rows[Math.max(0, Math.min(rows.length - 1, idx))]; if (r) setSelected(r.node.path); };
    switch (e.key) {
      case "ArrowDown": go(i < 0 ? 0 : i + 1); break;
      case "ArrowUp": go(i < 0 ? 0 : i - 1); break;
      case "ArrowRight":
        if (cur?.folder && !open.has(cur.path)) setOpen((o) => new Set(o).add(cur.path));
        else if (cur?.folder) go(i + 1);
        break;
      case "ArrowLeft":
        if (cur?.folder && open.has(cur.path)) setOpen((o) => { const n = new Set(o); n.delete(cur.path); return n; });
        else if (cur && cur.path.includes("/")) setSelected(parentOf(cur.path));
        break;
      case "Enter":
        if (!cur) return;
        if (cur.folder) setOpen((o) => { const n = new Set(o); if (n.has(cur.path)) n.delete(cur.path); else n.add(cur.path); return n; });
        else onOpenFile(cur.path);
        break;
      case "F2": if (!cur) return; startRename(cur.path); break;
      case "Delete": if (!cur) return; remove(cur.path); break;
      default: return;
    }
    e.preventDefault();
  }

  function openMenu(e: React.MouseEvent, path: string | null) {
    e.preventDefault();
    e.stopPropagation();
    if (path) setSelected(path);
    setMenu({ x: Math.min(e.clientX, window.innerWidth - 190), y: Math.min(e.clientY, window.innerHeight - 190), path });
  }

  const input = (e: NonNullable<Edit>, depth: number) => (
    <NameInput
      key={e.kind === "rename" ? `r:${e.path}` : `n:${e.parent}:${e.kind}`}
      depth={depth}
      folder={e.kind === "rename" ? e.folder : e.kind === "folder"}
      initial={e.kind === "rename" ? e.path.split("/").pop()! : ""}
      selectBase={e.kind === "rename" && !e.folder}
      check={(v) => check(v, e)}
      onSubmit={(v) => submit(v, e)}
      onCancel={() => { setEdit(null); boxRef.current?.focus(); }}
    />
  );

  const alvo = targetFolder();
  const tb = "flex items-center gap-0.5 rounded p-1 text-xs text-muted hover:bg-raised hover:text-ink disabled:opacity-40";

  return (
    <div className="flex min-h-0 flex-1 flex-col">
      <div className="flex items-center gap-0.5 border-b border-line px-2 py-1" role="toolbar" aria-label="Ações da árvore">
        <span className="mr-auto min-w-0 truncate text-[11px] text-faint" title={`Destino de novo item: ${alvo || "raiz"}`}>{alvo || "raiz"}</span>
        <button disabled={busy || travado(alvo)} onClick={() => startCreate("file")} className={tb} title="Novo arquivo" aria-label="Novo arquivo"><Icon name="file" className="h-3.5 w-3.5" />+</button>
        <button disabled={busy || travado(alvo)} onClick={() => startCreate("folder")} className={tb} title="Nova pasta" aria-label="Nova pasta"><Icon name="folder" className="h-3.5 w-3.5" />+</button>
        <button onClick={collapseAll} className={tb} title="Recolher tudo" aria-label="Recolher tudo"><Icon name="shrink" className="h-3.5 w-3.5" /></button>
        <button disabled={busy} onClick={onRefresh} className={tb} title="Atualizar" aria-label="Atualizar"><Icon name="refresh" className="h-3.5 w-3.5" /></button>
      </div>
      <div
        ref={boxRef}
        role="tree"
        aria-label="Documentos"
        tabIndex={0}
        onKeyDown={onKeyDown}
        onClick={(e) => { if (e.target === e.currentTarget) setSelected(null); }}
        onContextMenu={(e) => openMenu(e, null)}
        onDragOver={(e) => { if (dragging.current && e.target === e.currentTarget) { e.preventDefault(); setDragOver(""); } }}
        onDragLeave={(e) => { if (e.target === e.currentTarget) setDragOver(null); }}
        onDrop={(e) => { if (e.target !== e.currentTarget) return; e.preventDefault(); const p = dragging.current; dragging.current = null; setDragOver(null); if (p) move(p, ""); }}
        className={`thin-scroll min-h-0 flex-1 overflow-y-auto p-1 outline-none ${dragOver === "" ? "bg-accent-soft/40" : ""}`}
      >
        {edit && edit.kind !== "rename" && edit.parent === "" && input(edit, 0)}
        {rows.length === 0 && !edit && <p className="p-3 text-xs text-faint">Vazio. Use “Novo arquivo”, “Nova pasta” ou “+” para importar sua pasta de docs.</p>}
        {rows.map(({ node: n, depth }) => {
          const isOpen = open.has(n.path);
          const sel = selected === n.path;
          const renomeando = edit?.kind === "rename" && edit.path === n.path;
          return (
            <div key={n.path}>
              {renomeando ? input(edit!, depth) : (
                <div
                  role="treeitem"
                  aria-selected={sel}
                  aria-expanded={n.folder ? isOpen : undefined}
                  data-path={n.path}
                  draggable={!edit && !travado(n.path)}
                  onDragStart={(e) => { dragging.current = n.path; e.dataTransfer.setData("text/plain", n.path); e.dataTransfer.effectAllowed = "move"; }}
                  onDragEnd={() => { dragging.current = null; setDragOver(null); }}
                  onDragOver={(e) => { if (dragging.current && n.folder) { e.preventDefault(); e.stopPropagation(); setDragOver(n.path); } }}
                  onDragLeave={() => setDragOver((d) => (d === n.path ? null : d))}
                  onDrop={(e) => { if (!n.folder) return; e.preventDefault(); e.stopPropagation(); const p = dragging.current; dragging.current = null; setDragOver(null); if (p) move(p, n.path); }}
                  className={`group flex cursor-pointer items-center gap-1 rounded-md py-1 pr-1 text-[13px] ${
                    dragOver === n.path ? "bg-accent-soft ring-1 ring-accent" : sel ? "bg-accent-soft text-accent" : activePath === n.path ? "bg-raised" : "hover:bg-raised"
                  }`}
                  style={{ paddingLeft: 6 + depth * 12 }}
                  onClick={(e) => {
                    e.stopPropagation();
                    boxRef.current?.focus();
                    setSelected(n.path);
                    if (n.folder) setOpen((o) => { const s = new Set(o); if (isOpen) s.delete(n.path); else s.add(n.path); return s; });
                    else onOpenFile(n.path);
                  }}
                  onContextMenu={(e) => openMenu(e, n.path)}
                >
                  {n.folder ? <Icon name="chevron" className={`h-3 w-3 shrink-0 text-faint transition ${isOpen ? "rotate-90" : ""}`} /> : <span className="w-3 shrink-0" />}
                  <Icon name={n.folder ? "folder" : "file"} className={`h-3.5 w-3.5 shrink-0 ${n.folder ? "text-accent" : "text-faint"}`} />
                  <span className="truncate">{n.name}</span>
                  {(n.path === AREA_TRAVADA || n.path === `${AREA_TRAVADA}/Módulos`) && (
                    <span className="ml-1 shrink-0 rounded border border-line px-1 text-[10px] text-faint" title={MSG_TRAVADA}>🔒 Mantida pelo agente</span>
                  )}
                  {!travado(n.path) && (
                    <button
                      onClick={(e) => { e.stopPropagation(); setSelected(n.path); startRename(n.path); }}
                      className="ml-auto shrink-0 rounded p-1 text-muted hover:text-ink md:hidden"
                      aria-label={n.folder ? "Renomear pasta" : "Renomear arquivo"}
                      title="Renomear"
                    ><Icon name="edit" className="h-4 w-4" /></button>
                  )}
                  <button
                    onClick={(e) => { e.stopPropagation(); openMenu(e, n.path); }}
                    className={`${travado(n.path) ? "ml-auto " : ""}shrink-0 rounded p-1 text-faint hover:text-ink md:ml-auto md:hidden md:p-0.5 md:group-hover:block`}
                    aria-label="Mais ações"
                    title="Mais ações"
                  ><Icon name="more" className="h-4 w-4 md:h-3 md:w-3" /></button>
                </div>
              )}
              {edit && edit.kind !== "rename" && edit.parent === n.path && n.folder && isOpen && input(edit, depth + 1)}
            </div>
          );
        })}
      </div>

      {menu && createPortal(
        <div
          role="menu"
          style={{ left: menu.x, top: menu.y }}
          className="fixed z-[80] w-44 rounded-lg border border-line bg-panel py-1 text-[13px] shadow-xl"
          onClick={(e) => e.stopPropagation()}
          onContextMenu={(e) => e.preventDefault()}
        >
          {!travado(menu.path) && (
            <>
              <MenuItem onClick={() => startCreate("file", menu.path)}>Novo arquivo</MenuItem>
              <MenuItem onClick={() => startCreate("folder", menu.path)}>Nova pasta</MenuItem>
            </>
          )}
          {travado(menu.path) && <p className="px-3 py-1 text-[11px] text-faint">🔒 Mantida pelo agente (somente leitura)</p>}
          {menu.path && (
            <>
              {!travado(menu.path) && (
                <>
                  <div className="my-1 border-t border-line" />
                  <MenuItem onClick={() => startRename(menu.path)} hint="F2">Renomear</MenuItem>
                  <MenuItem onClick={() => remove(menu.path)} hint="Del" danger>Apagar</MenuItem>
                </>
              )}
              <div className="my-1 border-t border-line" />
              <MenuItem onClick={() => copyPath(menu.path)}>Copiar caminho</MenuItem>
            </>
          )}
        </div>,
        document.body,
      )}
    </div>
  );
}

function MenuItem({ children, onClick, hint, danger }: { children: React.ReactNode; onClick: () => void; hint?: string; danger?: boolean }) {
  return (
    <button role="menuitem" onClick={onClick} className={`flex w-full items-center px-3 py-1.5 text-left hover:bg-raised ${danger ? "text-danger" : ""}`}>
      <span className="flex-1">{children}</span>
      {hint && <span className="text-[11px] text-faint">{hint}</span>}
    </button>
  );
}

/** Campo de nome dentro da árvore. Enter confirma, Esc cancela, clicar fora confirma se tiver texto. */
function NameInput({ depth, folder, initial, selectBase, check, onSubmit, onCancel }: {
  depth: number; folder: boolean; initial: string; selectBase: boolean;
  check: (v: string) => Check; onSubmit: (v: string) => Promise<boolean>; onCancel: () => void;
}) {
  const [value, setValue] = useState(initial);
  const [tried, setTried] = useState(false); // erro "vazio" só depois de tentar confirmar
  const ref = useRef<HTMLInputElement>(null);
  const finished = useRef(false);
  const c = check(value);

  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    el.focus();
    const dot = initial.lastIndexOf(".");
    el.setSelectionRange(0, selectBase && dot > 0 ? dot : initial.length);
  }, []); // eslint-disable-line react-hooks/exhaustive-deps

  async function confirmar() {
    if (finished.current) return;
    if (!value.trim()) { finished.current = true; onCancel(); return; }
    if (c.error) { setTried(true); return; }
    finished.current = true;
    const ok = await onSubmit(value);
    if (!ok) { finished.current = false; ref.current?.focus(); }
  }

  const erro = c.error && (value.trim() || tried) ? c.error : null;
  return (
    <div style={{ paddingLeft: 6 + depth * 12 }} className="pr-1 py-0.5">
      <div className="flex items-center gap-1">
        <span className="w-3 shrink-0" />
        <Icon name={folder ? "folder" : "file"} className={`h-3.5 w-3.5 shrink-0 ${folder ? "text-accent" : "text-faint"}`} />
        <input
          ref={ref}
          value={value}
          maxLength={500}
          spellCheck={false}
          aria-label={folder ? "Nome da pasta" : "Nome do arquivo"}
          aria-invalid={!!erro}
          placeholder={folder ? "nome-da-pasta" : "nome-do-arquivo.md"}
          onChange={(e) => { setValue(e.target.value); setTried(false); }}
          onClick={(e) => e.stopPropagation()}
          onKeyDown={(e) => {
            e.stopPropagation();
            if (e.key === "Enter") { e.preventDefault(); confirmar(); }
            else if (e.key === "Escape") { e.preventDefault(); finished.current = true; onCancel(); }
          }}
          onBlur={() => { if (!finished.current) confirmar(); }}
          className={`min-w-0 flex-1 rounded border bg-transparent px-1.5 py-0.5 text-[13px] outline-none ${erro ? "border-danger" : "border-accent"}`}
        />
      </div>
      {erro && <p className="ml-[34px] mt-0.5 text-[11px] text-danger" role="alert">{erro}</p>}
      {!erro && c.hint && (
        <p className="ml-[34px] mt-0.5 text-[11px] text-faint">
          Sugestão no padrão de nomes:{" "}
          <button
            type="button"
            onMouseDown={(e) => e.preventDefault()}
            onClick={() => { setValue(c.hint!); ref.current?.focus(); }}
            className="font-mono text-accent hover:underline"
          >{c.hint}</button>
        </p>
      )}
    </div>
  );
}
