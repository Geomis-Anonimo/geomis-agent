"use client";

import { Icon } from "@/components/icons";
import { Badge } from "@/components/ui";
import { brl, comSinal, dataCurta, rotuloTransacao, type Transacao } from "./tipos";

/* Componentes do protótipo de Finanças, com as cores do tema atual (claro/escuro). Sidebar e NavItem são os do painel. */

export const SOFT_WARN = "bg-[color-mix(in_srgb,var(--color-warn)_14%,transparent)] text-warn";

export function PaneHeader({ icon, title, path }: { icon: string; title: string; path: string }) {
  return (
    <header className="flex h-10 min-w-0 shrink-0 items-center gap-2 border-b border-line bg-panel px-3">
      <Icon name={icon} className="h-4 w-4 shrink-0 text-muted" />
      <span className="shrink-0 text-xs font-medium">{title}</span>
      <span className="truncate font-mono text-[11px] text-faint">{path}</span>
    </header>
  );
}

export function Kpi({ label, value, note, tone }: { label: string; value: string; note?: string; tone?: "good" | "warn" | "danger" }) {
  const cor = tone === "good" ? "text-ok" : tone === "warn" ? "text-warn" : tone === "danger" ? "text-danger" : "";
  return (
    <div className="flex min-w-0 flex-col gap-2 rounded-[14px] border border-line bg-raised px-4 py-3.5">
      <span className="text-xs text-muted">{label}</span>
      <b className={`truncate font-display text-2xl font-semibold leading-none tracking-tight ${cor}`}>{value}</b>
      {note && <i className="font-mono text-[11px] font-medium not-italic text-faint">{note}</i>}
    </div>
  );
}

/** Inicial do banco no lugar do logotipo (a política de segurança do painel não carrega imagem de fora). */
export function Logo({ nome, manual }: { nome: string; manual?: boolean }) {
  return (
    <span aria-hidden="true" className="flex h-6 w-6 shrink-0 items-center justify-center rounded-[7px] bg-accent-soft text-[11px] font-semibold text-accent">
      {manual ? "$" : nome.trim().charAt(0).toUpperCase()}
    </span>
  );
}

export function TxRow({ t, onClick, ativa }: { t: Transacao; onClick?: () => void; ativa?: boolean }) {
  const pendente = t.status === "PENDENTE";
  return (
    <button type="button" onClick={onClick} disabled={!onClick}
      className={`flex w-full items-center gap-2 border-b border-line px-3 py-2.5 text-left @lg:gap-3 @lg:px-4 ${ativa ? "bg-accent-soft" : onClick ? "hover:bg-raised" : ""}`}>
      <span className="w-11 shrink-0 font-mono text-[11px] text-faint">{dataCurta(t.data)}</span>
      <span className="hidden @lg:flex"><Logo nome={t.conta} manual={t.origem === "manual"} /></span>
      <span className="flex min-w-0 flex-1 flex-col">
        <b className="truncate text-[13px] font-semibold">{t.descricao}</b>
        <span className="truncate text-[11px] text-muted">{pendente && <span className="text-warn @lg:hidden">pendente · </span>}{rotuloTransacao(t)}</span>
      </span>
      {t.origem === "manual" && <span className="hidden rounded-full border border-dashed border-line px-2 py-0.5 text-[10px] font-semibold text-muted @lg:inline">manual</span>}
      {pendente && <span className={`hidden rounded-full px-2 py-0.5 text-[10px] font-semibold @lg:inline ${SOFT_WARN}`}>pendente</span>}
      {t.categoria && <span className="hidden max-w-40 truncate rounded-full border border-line bg-raised px-2 py-0.5 text-[11px] font-semibold text-muted @2xl:inline">{t.categoria}</span>}
      <span className={`shrink-0 text-right @lg:w-28 font-mono text-[13px] font-semibold ${pendente ? "text-muted" : t.sentido === "ENTRADA" ? "text-ok" : ""}`}>{comSinal(t)}</span>
    </button>
  );
}

export function AccountCard({ nome, tipo, saldoCents, estado, rodape, sub }: {
  nome: string; tipo: string; saldoCents: number; estado: "ok" | "warn" | "manual"; rodape: string; sub?: string;
}) {
  return (
    <div className={`flex min-w-0 flex-col gap-3 rounded-[14px] border bg-raised p-4 ${estado === "warn" ? "border-warn" : "border-line"} ${estado === "manual" ? "border-dashed" : ""}`}>
      <div className="flex items-center gap-2.5">
        <Logo nome={nome} manual={estado === "manual"} />
        <div className="min-w-0">
          <b className="block truncate text-sm font-semibold">{nome}</b>
          <span className="block truncate text-[11px] text-muted">{tipo}</span>
        </div>
      </div>
      <div className="font-display text-[22px] font-semibold leading-none">{brl(saldoCents)}</div>
      <div className="flex flex-wrap items-center justify-between gap-x-2 gap-y-1 font-mono text-[11px]">
        <span className={`flex items-center gap-1.5 ${estado === "warn" ? "text-warn" : "text-muted"}`}>
          <i className={`h-[7px] w-[7px] shrink-0 rounded-full ${estado === "warn" ? "bg-warn" : estado === "manual" ? "bg-faint" : "bg-ok"}`} />
          {rodape}
        </span>
        {sub && <span className="text-faint">{sub}</span>}
      </div>
    </div>
  );
}

/** Linha de orçamento do protótipo: será usada pela parte 2. */
export function BudgetRow({ category, spent, pct }: { category: string; spent: string; pct: number }) {
  const cor = pct > 100 ? "bg-danger" : pct >= 80 ? "bg-warn" : "bg-ok";
  return (
    <div className="flex flex-col gap-2 px-4 py-3">
      <div className="flex items-center gap-2">
        <i className={`h-2 w-2 rounded-full ${cor}`} />
        <b className="text-[13px] font-semibold">{category}</b>
        <span className="ml-auto font-mono text-xs text-muted">{spent}</span>
        <Badge tone={pct > 100 ? "danger" : pct >= 80 ? "warn" : "ok"}>{pct}%</Badge>
      </div>
      <div className="h-1.5 overflow-hidden rounded-full border border-line bg-raised">
        <div className={`h-full rounded-full ${cor}`} style={{ width: `${Math.min(100, Math.max(0, pct))}%` }} />
      </div>
    </div>
  );
}

export function Cartao({ titulo, extra, children, className = "" }: { titulo: string; extra?: React.ReactNode; children: React.ReactNode; className?: string }) {
  return (
    <section className={`flex min-w-0 flex-col overflow-hidden rounded-[14px] border border-line bg-panel ${className}`}>
      <div className="flex flex-wrap items-center gap-2.5 border-b border-line px-4 py-3">
        <b className="text-sm font-semibold">{titulo}</b>
        {extra}
      </div>
      {children}
    </section>
  );
}
