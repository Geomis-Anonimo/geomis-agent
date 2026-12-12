"use client";

import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from "react";
import { useRouter } from "next/navigation";

/**
 * Contexto automático do chat: cada painel aberto publica um resumo do que mostra
 * (título + texto). O chat envia todos junto com a mensagem. O dono não precisa selecionar nada.
 */
export type PaneContext = { title: string; text: string };

type Store = {
  set: (paneId: string, ctx: PaneContext | null) => void;
  all: () => PaneContext[];
  version: number;
  sitesBase: { domain: string; scheme: string };
};

const WorkspaceCtx = createContext<Store | null>(null);
const PaneIdCtx = createContext<string>("page");

export function WorkspaceProvider({ children, sitesDomain, sitesScheme }: { children: React.ReactNode; sitesDomain: string; sitesScheme: string }) {
  const map = useRef(new Map<string, PaneContext>());
  const [version, setVersion] = useState(0);
  const set = useCallback((paneId: string, ctx: PaneContext | null) => {
    const prev = map.current.get(paneId);
    if (ctx === null) {
      if (!prev) return;
      map.current.delete(paneId);
    } else {
      if (prev && prev.title === ctx.title && prev.text === ctx.text) return;
      map.current.set(paneId, ctx);
    }
    setVersion((v) => v + 1);
  }, []);
  const all = useCallback(() => [...map.current.values()], []);
  const value = useMemo(() => ({ set, all, version, sitesBase: { domain: sitesDomain, scheme: sitesScheme } }), [set, all, version, sitesDomain, sitesScheme]);
  return <WorkspaceCtx.Provider value={value}>{children}</WorkspaceCtx.Provider>;
}

export function PaneIdProvider({ id, children }: { id: string; children: React.ReactNode }) {
  return <PaneIdCtx.Provider value={id}>{children}</PaneIdCtx.Provider>;
}

export function useWorkspace(): Store {
  const s = useContext(WorkspaceCtx);
  if (!s) throw new Error("WorkspaceProvider ausente");
  return s;
}

/** Usado pelas views: publica o que está na tela como contexto do chat (máx. 6.000 caracteres). */
export function useShareContext(title: string, text: string) {
  const { set } = useWorkspace();
  const id = useContext(PaneIdCtx);
  useEffect(() => {
    set(id, text.trim() ? { title: title.slice(0, 120), text: text.slice(0, 6000) } : null);
  }, [id, set, title, text]);
  useEffect(() => () => set(id, null), [id, set]);
}

export function siteUrl(slug: string, base: { domain: string; scheme: string }): string | null {
  return base.domain ? `${base.scheme}://${slug}.${base.domain}` : null;
}

/** localStorage com try/catch: pode faltar, estar cheio ou bloqueado. */
export function loadLocal<T>(key: string, fallback: T): T {
  try {
    const v = localStorage.getItem(key);
    return v ? (JSON.parse(v) as T) : fallback;
  } catch {
    return fallback;
  }
}

export function saveLocal(key: string, value: unknown) {
  try {
    localStorage.setItem(key, JSON.stringify(value));
  } catch {
    // sem armazenamento: segue sem lembrar
  }
}

/** Pedido para abrir um documento: o painel de Documentos aberto atende; sem painel, vai para a página. */
export const OPEN_DOC_EVENT = "geomis:open-doc";
export type OpenDocDetail = { path: string; handled: boolean };

/** Link de tarefa/projeto: caminho .md abre em Documentos; http(s) abre em outra aba. */
export function useOpenLink(): (link: string) => void {
  const router = useRouter();
  return useCallback((link: string) => {
    const l = link.trim();
    if (/^https?:\/\//i.test(l)) { window.open(l, "_blank", "noopener,noreferrer"); return; }
    const detail: OpenDocDetail = { path: l.replace(/^\/+/, ""), handled: false };
    window.dispatchEvent(new CustomEvent<OpenDocDetail>(OPEN_DOC_EVENT, { detail }));
    if (!detail.handled) router.push(`/docs?path=${encodeURIComponent(detail.path)}`);
  }, [router]);
}
