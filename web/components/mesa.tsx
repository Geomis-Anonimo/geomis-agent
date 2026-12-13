"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { PaneIdProvider, loadLocal, saveLocal } from "@/lib/workspace";
import { Chat } from "./chat";
import { Icon } from "./icons";
import { useMe } from "@/lib/me";
import { MODULES, visibleModules, type ModuleId } from "./modules";

/**
 * Mesa: tela dividida como você quiser (até 3 colunas, até 3 painéis por coluna), cada painel com um módulo.
 * Tudo que está aberto vira contexto do chat automaticamente. O layout fica salvo neste navegador.
 */
type Pane = { id: string; view: ModuleId; size: number };
type Column = { id: string; size: number; panes: Pane[] };
type Layout = { columns: Column[]; chat: boolean; chatWidth: number };

const KEY = "geomis_mesa_v1";
const MOBILE_KEY = "geomis_mesa_mobile_v1";
const MAX_COLS = 3;
const MAX_ROWS = 3;
const uid = () => Math.random().toString(36).slice(2, 9);

const DEFAULT: Layout = {
  columns: [
    { id: "c1", size: 1, panes: [{ id: "p1", view: "tarefas", size: 1 }] },
    { id: "c2", size: 1, panes: [{ id: "p2", view: "lembretes", size: 1 }, { id: "p3", view: "docs", size: 1 }] },
  ],
  chat: true,
  chatWidth: 380,
};

function valid(l: Layout): boolean {
  return Array.isArray(l?.columns) && l.columns.length > 0 && l.columns.length <= MAX_COLS
    && l.columns.every((c) => c.panes.length > 0 && c.panes.length <= MAX_ROWS && c.panes.every((p) => p.view in MODULES));
}

export function Mesa() {
  const [layout, setLayout] = useState<Layout>(DEFAULT);
  const [loaded, setLoaded] = useState(false);
  const [mobileTab, setMobileTab] = useState<string>("chat");
  const [mobileMods, setMobileMods] = useState<ModuleId[] | null>(null); // null = segue os módulos do layout
  const [picker, setPicker] = useState(false);
  const me = useMe();

  useEffect(() => {
    const l = loadLocal<Layout>(KEY, DEFAULT);
    setLayout(valid(l) ? l : DEFAULT);
    const m = loadLocal<ModuleId[] | null>(MOBILE_KEY, null);
    if (Array.isArray(m)) setMobileMods(m.filter((id) => id in MODULES));
    setLoaded(true);
  }, []);
  useEffect(() => { if (loaded) saveLocal(KEY, layout); }, [layout, loaded]);
  useEffect(() => { if (loaded && mobileMods) saveLocal(MOBILE_KEY, mobileMods); }, [mobileMods, loaded]);

  const update = useCallback((fn: (l: Layout) => Layout) => setLayout((l) => fn(structuredClone(l))), []);

  function setView(paneId: string, view: ModuleId) {
    update((l) => { for (const c of l.columns) for (const p of c.panes) if (p.id === paneId) p.view = view; return l; });
  }
  function splitRight(colId: string, view: ModuleId) {
    update((l) => {
      if (l.columns.length >= MAX_COLS) return l;
      const i = l.columns.findIndex((c) => c.id === colId);
      l.columns.splice(i + 1, 0, { id: uid(), size: l.columns[i].size, panes: [{ id: uid(), view, size: 1 }] });
      return l;
    });
  }
  function splitDown(colId: string, paneId: string, view: ModuleId) {
    update((l) => {
      const c = l.columns.find((x) => x.id === colId)!;
      if (c.panes.length >= MAX_ROWS) return l;
      const i = c.panes.findIndex((p) => p.id === paneId);
      c.panes.splice(i + 1, 0, { id: uid(), view, size: c.panes[i].size });
      return l;
    });
  }
  function close(colId: string, paneId: string) {
    update((l) => {
      const c = l.columns.find((x) => x.id === colId)!;
      c.panes = c.panes.filter((p) => p.id !== paneId);
      if (c.panes.length === 0) l.columns = l.columns.filter((x) => x.id !== colId);
      if (l.columns.length === 0) l.columns = [{ id: uid(), size: 1, panes: [{ id: uid(), view: "docs", size: 1 }] }];
      return l;
    });
  }

  const panes = layout.columns.flatMap((c) => c.panes.map((p) => ({ col: c.id, pane: p })));
  const mobile = useIsMobile();
  if (mobile === null) return null;

  if (mobile) {
    /* Celular: o usuário escolhe quais módulos ficam nas abas (independente do layout do desktop) */
    const allowed = visibleModules(me?.admin ?? false);
    const fromLayout = [...new Set(panes.map((x) => x.pane.view))];
    const mods = (mobileMods ?? fromLayout).filter((id) => id in MODULES);
    const active = mobileTab === "chat" || mods.some((id) => `m-${id}` === mobileTab) ? mobileTab : "chat";
    const toggle = (id: ModuleId) => setMobileMods((cur) => {
      const base = cur ?? fromLayout;
      return base.includes(id) ? base.filter((x) => x !== id) : [...base, id];
    });
    const move = (id: ModuleId, dir: -1 | 1) => setMobileMods((cur) => {
      const base = [...(cur ?? fromLayout)];
      const i = base.indexOf(id);
      const j = i + dir;
      if (i < 0 || j < 0 || j >= base.length) return base;
      [base[i], base[j]] = [base[j], base[i]];
      return base;
    });
    return (
      <div className="flex h-full flex-col">
        <div className="flex shrink-0 items-center border-b border-line bg-panel">
          <div className="thin-scroll flex min-w-0 flex-1 gap-1 overflow-x-auto px-2 py-1.5">
            <TabBtn active={active === "chat"} onClick={() => setMobileTab("chat")} icon="chat" label="Chat" />
            {mods.map((id) => (
              <TabBtn key={id} active={active === `m-${id}`} onClick={() => setMobileTab(`m-${id}`)} icon={MODULES[id].icon} label={MODULES[id].label} />
            ))}
          </div>
          <button onClick={() => setPicker((v) => !v)} aria-label="Escolher módulos das abas" title="Escolher módulos das abas"
            className={`mr-2 shrink-0 rounded-lg px-2.5 py-1.5 text-xs ${picker ? "bg-accent-soft font-medium text-accent" : "text-muted"}`}>
            Módulos
          </button>
        </div>
        {picker && (
          <div className="thin-scroll max-h-[60%] shrink-0 overflow-y-auto border-b border-line bg-panel p-2">
            <p className="px-1 pb-1 text-xs text-muted">Escolha os módulos que aparecem nas abas. Os abertos viram contexto do chat.</p>
            {allowed.map((id) => {
              const on = mods.includes(id);
              return (
                <div key={id} className="flex items-center gap-2 rounded px-1 py-1.5 text-sm">
                  <label className="flex min-w-0 flex-1 items-center gap-2">
                    <input type="checkbox" checked={on} onChange={() => toggle(id)} />
                    <Icon name={MODULES[id].icon} className="h-4 w-4 text-accent" /> {MODULES[id].label}
                  </label>
                  {on && (
                    <span className="flex shrink-0">
                      <button onClick={() => move(id, -1)} className="rounded px-2 py-0.5 text-muted" aria-label={`Mover ${MODULES[id].label} para a esquerda`}>←</button>
                      <button onClick={() => move(id, 1)} className="rounded px-2 py-0.5 text-muted" aria-label={`Mover ${MODULES[id].label} para a direita`}>→</button>
                    </span>
                  )}
                </div>
              );
            })}
            <button onClick={() => setPicker(false)} className="mt-1 w-full rounded-lg bg-accent px-3 py-2 text-sm font-medium text-accent-ink">Pronto</button>
          </div>
        )}
        <div className="relative min-h-0 flex-1">
          <div className={active === "chat" ? "h-full" : "hidden"}><Chat /></div>
          {mods.map((id) => {
            const View = MODULES[id].View;
            return (
              <div key={id} className={active === `m-${id}` ? "thin-scroll h-full overflow-y-auto p-3" : "hidden"}>
                <PaneIdProvider id={`m-${id}`}><View /></PaneIdProvider>
              </div>
            );
          })}
        </div>
      </div>
    );
  }

  return (
      /* Desktop: colunas redimensionáveis + chat */
      <div className="flex h-full">
        <Splitter
          direction="row"
          sizes={layout.columns.map((c) => c.size)}
          onResize={(sizes) => update((l) => { l.columns.forEach((c, i) => (c.size = sizes[i])); return l; })}
          className="min-w-0 flex-1"
        >
          {layout.columns.map((col) => (
            <Splitter
              key={col.id}
              direction="column"
              sizes={col.panes.map((p) => p.size)}
              onResize={(sizes) => update((l) => { const c = l.columns.find((x) => x.id === col.id)!; c.panes.forEach((p, i) => (p.size = sizes[i])); return l; })}
              className="h-full min-w-0"
            >
              {col.panes.map((pane) => {
                const View = MODULES[pane.view].View;
                return (
                  <section key={pane.id} className="flex h-full min-h-0 flex-col overflow-hidden rounded-xl border border-line bg-ground">
                    <PaneHeader
                      view={pane.view}
                      canSplitRight={layout.columns.length < MAX_COLS}
                      canSplitDown={col.panes.length < MAX_ROWS}
                      onChange={(v) => setView(pane.id, v)}
                      onSplitRight={(v) => splitRight(col.id, v)}
                      onSplitDown={(v) => splitDown(col.id, pane.id, v)}
                      onClose={() => close(col.id, pane.id)}
                    />
                    <div className="thin-scroll min-h-0 flex-1 overflow-auto p-3">
                      <PaneIdProvider id={pane.id}><View /></PaneIdProvider>
                    </div>
                  </section>
                );
              })}
            </Splitter>
          ))}
        </Splitter>

        {layout.chat ? (
          <>
            <DragHandle direction="row" onDrag={(dx) => update((l) => { l.chatWidth = Math.min(640, Math.max(300, l.chatWidth - dx)); return l; })} />
            <div style={{ width: layout.chatWidth }} className="h-full shrink-0 border-l border-line">
              <Chat onClose={() => update((l) => { l.chat = false; return l; })} />
            </div>
          </>
        ) : (
          <button onClick={() => update((l) => { l.chat = true; return l; })}
            className="m-2 flex h-fit items-center gap-1.5 self-start rounded-lg bg-accent px-3 py-2 text-sm font-medium text-accent-ink shadow">
            <Icon name="chat" /> Chat
          </button>
        )}
      </div>
  );
}

function useIsMobile(): boolean | null {
  const [m, setM] = useState<boolean | null>(null);
  useEffect(() => {
    const mq = window.matchMedia("(max-width: 767px)");
    const on = () => setM(mq.matches);
    on();
    mq.addEventListener("change", on);
    return () => mq.removeEventListener("change", on);
  }, []);
  return m;
}

function TabBtn({ active, onClick, icon, label }: { active: boolean; onClick: () => void; icon: string; label: string }) {
  return (
    <button onClick={onClick} className={`flex shrink-0 items-center gap-1.5 rounded-lg px-2.5 py-1.5 text-xs ${active ? "bg-accent-soft font-medium text-accent" : "text-muted"}`}>
      <Icon name={icon} className="h-3.5 w-3.5" /> {label}
    </button>
  );
}

function PaneHeader({ view, canSplitRight, canSplitDown, onChange, onSplitRight, onSplitDown, onClose }: {
  view: ModuleId; canSplitRight: boolean; canSplitDown: boolean; onChange: (v: ModuleId) => void;
  onSplitRight: (v: ModuleId) => void; onSplitDown: (v: ModuleId) => void; onClose: () => void;
}) {
  const [menu, setMenu] = useState<"right" | "down" | null>(null);
  const ids = visibleModules(useMe()?.admin ?? false);
  return (
    <header className="relative flex shrink-0 items-center gap-1 border-b border-line bg-panel px-2 py-1">
      <Icon name={MODULES[view].icon} className="h-3.5 w-3.5 text-accent" />
      <select value={view} onChange={(e) => onChange(e.target.value as ModuleId)} className="rounded bg-transparent py-0.5 text-xs font-semibold outline-none" aria-label="Módulo do painel">
        {(ids.includes(view) ? ids : [view, ...ids]).map((id) => <option key={id} value={id}>{MODULES[id].label}</option>)}
      </select>
      <span className="ml-auto flex">
        <button disabled={!canSplitRight} onClick={() => setMenu(menu === "right" ? null : "right")} className="rounded p-1 text-faint hover:bg-raised hover:text-ink disabled:opacity-30" title="Dividir à direita"><Icon name="splitH" className="h-3.5 w-3.5" /></button>
        <button disabled={!canSplitDown} onClick={() => setMenu(menu === "down" ? null : "down")} className="rounded p-1 text-faint hover:bg-raised hover:text-ink disabled:opacity-30" title="Dividir abaixo"><Icon name="splitV" className="h-3.5 w-3.5" /></button>
        <button onClick={onClose} className="rounded p-1 text-faint hover:bg-raised hover:text-ink" title="Fechar painel"><Icon name="close" className="h-3.5 w-3.5" /></button>
      </span>
      {menu && (
        <div className="absolute right-2 top-full z-30 mt-1 w-44 rounded-lg border border-line bg-panel p-1 shadow-lg" onMouseLeave={() => setMenu(null)}>
          <p className="px-2 py-1 text-[10px] uppercase tracking-wide text-faint">Abrir {menu === "right" ? "à direita" : "abaixo"}</p>
          {ids.map((id) => (
            <button key={id} onClick={() => { (menu === "right" ? onSplitRight : onSplitDown)(id); setMenu(null); }}
              className="flex w-full items-center gap-2 rounded px-2 py-1.5 text-left text-xs hover:bg-raised">
              <Icon name={MODULES[id].icon} className="h-3.5 w-3.5" /> {MODULES[id].label}
            </button>
          ))}
        </div>
      )}
    </header>
  );
}

/** Divide o espaço em partes proporcionais com alças de arrastar entre elas. */
function Splitter({ direction, sizes, onResize, children, className = "" }: {
  direction: "row" | "column"; sizes: number[]; onResize: (s: number[]) => void; children: React.ReactNode[]; className?: string;
}) {
  const ref = useRef<HTMLDivElement>(null);
  const total = sizes.reduce((a, b) => a + b, 0) || 1;
  function drag(i: number, delta: number) {
    const el = ref.current;
    if (!el) return;
    const px = direction === "row" ? el.clientWidth : el.clientHeight;
    const unit = (delta / px) * total;
    const next = [...sizes];
    const min = total * 0.12;
    const a = next[i] + unit;
    const b = next[i + 1] - unit;
    if (a < min || b < min) return;
    next[i] = a;
    next[i + 1] = b;
    onResize(next);
  }
  return (
    <div ref={ref} className={`flex gap-0 p-1.5 ${direction === "row" ? "flex-row" : "flex-col"} ${className}`}>
      {children.map((child, i) => (
        <div key={i} className="contents">
          <div style={{ flex: `${sizes[i] / total} 1 0` }} className={direction === "row" ? "h-full min-w-0" : "min-h-0 w-full"}>{child}</div>
          {i < children.length - 1 && <DragHandle direction={direction} onDrag={(d) => drag(i, d)} />}
        </div>
      ))}
    </div>
  );
}

function DragHandle({ direction, onDrag }: { direction: "row" | "column"; onDrag: (delta: number) => void }) {
  const cb = useRef(onDrag);
  cb.current = onDrag; // sempre a versão mais nova (tamanhos atualizados a cada movimento)
  function start(e: React.PointerEvent) {
    e.preventDefault();
    let last = direction === "row" ? e.clientX : e.clientY;
    const move = (ev: PointerEvent) => {
      const cur = direction === "row" ? ev.clientX : ev.clientY;
      cb.current(cur - last);
      last = cur;
    };
    const up = () => { window.removeEventListener("pointermove", move); window.removeEventListener("pointerup", up); document.body.style.userSelect = ""; };
    document.body.style.userSelect = "none";
    window.addEventListener("pointermove", move);
    window.addEventListener("pointerup", up);
  }
  return (
    <div
      role="separator"
      aria-orientation={direction === "row" ? "vertical" : "horizontal"}
      onPointerDown={start}
      className={`group flex shrink-0 items-center justify-center ${direction === "row" ? "w-1.5 cursor-col-resize" : "h-1.5 cursor-row-resize"}`}
    >
      <span className={`rounded-full bg-line transition group-hover:bg-accent ${direction === "row" ? "h-8 w-0.5" : "h-0.5 w-8"}`} />
    </div>
  );
}
