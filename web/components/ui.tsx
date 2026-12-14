"use client";

import { useState } from "react";

export const inputCls =
  "w-full rounded-lg border border-line bg-ground px-3 py-2 text-base sm:text-sm outline-none transition focus:border-accent disabled:opacity-60";

export function Button({
  variant = "primary", size = "md", className = "", ...props
}: React.ButtonHTMLAttributes<HTMLButtonElement> & { variant?: "primary" | "ghost" | "danger" | "outline"; size?: "sm" | "md" }) {
  const base = "inline-flex items-center justify-center gap-1.5 rounded-lg font-medium transition disabled:cursor-not-allowed disabled:opacity-50";
  const sizes = size === "sm" ? "px-2.5 py-1 text-xs" : "px-3.5 py-2 text-sm";
  const variants = {
    primary: "bg-accent text-accent-ink hover:bg-accent-hover",
    outline: "border border-line text-ink hover:border-accent hover:text-accent",
    ghost: "text-muted hover:bg-raised hover:text-ink",
    danger: "border border-line text-muted hover:border-danger hover:text-danger",
  }[variant];
  return <button {...props} className={`${base} ${sizes} ${variants} ${className}`} />;
}

export function Badge({ tone = "neutral", children }: { tone?: "neutral" | "accent" | "warn" | "danger" | "ok"; children: React.ReactNode }) {
  const tones = {
    neutral: "bg-raised text-muted",
    accent: "bg-accent-soft text-accent",
    ok: "bg-[color-mix(in_srgb,var(--color-ok)_15%,transparent)] text-ok",
    warn: "bg-[color-mix(in_srgb,var(--color-warn)_15%,transparent)] text-warn",
    danger: "bg-[color-mix(in_srgb,var(--color-danger)_15%,transparent)] text-danger",
  }[tone];
  return <span className={`inline-flex items-center rounded-md px-1.5 py-0.5 text-[11px] font-medium ${tones}`}>{children}</span>;
}

export function Toggle({ checked, onChange, disabled, label }: { checked: boolean; onChange: (v: boolean) => void; disabled?: boolean; label?: string }) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      aria-label={label}
      disabled={disabled}
      onClick={() => onChange(!checked)}
      className={`relative h-5 w-9 shrink-0 rounded-full transition disabled:opacity-50 ${checked ? "bg-accent" : "bg-line"}`}
    >
      <span className={`absolute top-0.5 h-4 w-4 rounded-full bg-panel shadow transition-all ${checked ? "left-[18px]" : "left-0.5"}`} />
    </button>
  );
}

export function Field({ label, hint, children, className = "" }: { label: string; hint?: string; children: React.ReactNode; className?: string }) {
  return (
    <label className={`block ${className}`}>
      <span className="mb-1 block text-xs font-medium text-muted">{label}</span>
      {children}
      {hint && <span className="mt-1 block text-[11px] text-faint">{hint}</span>}
    </label>
  );
}

export function Card({ title, actions, children, className = "" }: { title?: React.ReactNode; actions?: React.ReactNode; children: React.ReactNode; className?: string }) {
  return (
    <section className={`min-w-0 rounded-xl border border-line bg-panel ${className}`}>
      {(title || actions) && (
        <header className="flex flex-wrap items-center justify-between gap-x-3 gap-y-2 border-b border-line px-4 py-3">
          <h3 className="text-sm font-semibold">{title}</h3>
          <div className="flex items-center gap-2">{actions}</div>
        </header>
      )}
      <div className="p-4">{children}</div>
    </section>
  );
}

export function Empty({ children }: { children: React.ReactNode }) {
  return <p className="rounded-lg border border-dashed border-line px-4 py-6 text-center text-sm text-faint">{children}</p>;
}

export type Msg = { kind: "ok" | "err"; text: string } | null;

export function Notice({ msg, onClose }: { msg: Msg; onClose?: () => void }) {
  if (!msg) return null;
  return (
    <div
      role={msg.kind === "err" ? "alert" : "status"}
      className={`flex items-start justify-between gap-3 whitespace-pre-line rounded-lg px-3 py-2 text-sm ${
        msg.kind === "ok" ? "bg-[color-mix(in_srgb,var(--color-ok)_15%,transparent)] text-ok" : "bg-[color-mix(in_srgb,var(--color-danger)_12%,transparent)] text-danger"
      }`}
    >
      <span>{msg.text}</span>
      {onClose && <button onClick={onClose} className="opacity-70 hover:opacity-100" aria-label="Fechar">×</button>}
    </div>
  );
}

/** Executa uma ação com estado de carregamento e mensagem. */
export function useAction() {
  const [busy, setBusy] = useState(false);
  const [msg, setMsg] = useState<Msg>(null);
  async function run<T>(fn: () => Promise<T>, ok?: string): Promise<T | undefined> {
    setBusy(true);
    setMsg(null);
    try {
      const r = await fn();
      if (ok) setMsg({ kind: "ok", text: ok });
      return r;
    } catch (e) {
      setMsg({ kind: "err", text: (e as Error).message });
      return undefined;
    } finally {
      setBusy(false);
    }
  }
  return { busy, msg, setMsg, run };
}

export function Modal({ title, onClose, children, wide }: { title: string; onClose: () => void; children: React.ReactNode; wide?: boolean }) {
  return (
    <div className="fixed inset-0 z-[70] flex items-end justify-center bg-black/40 p-0 sm:items-center sm:p-6" onClick={onClose}>
      <div
        role="dialog"
        aria-modal="true"
        aria-label={title}
        onClick={(e) => e.stopPropagation()}
        className={`max-h-[92dvh] w-full overflow-auto rounded-t-2xl border border-line bg-panel shadow-xl sm:rounded-2xl ${wide ? "sm:max-w-3xl" : "sm:max-w-lg"}`}
      >
        <header className="sticky top-0 flex items-center justify-between border-b border-line bg-panel px-5 py-3">
          <h2 className="text-base font-semibold">{title}</h2>
          <button onClick={onClose} className="text-xl leading-none text-muted hover:text-ink" aria-label="Fechar">×</button>
        </header>
        <div className="p-5">{children}</div>
      </div>
    </div>
  );
}

export function ViewHeader({ title, subtitle, actions }: { title: string; subtitle?: string; actions?: React.ReactNode }) {
  return (
    <div className="mb-4 flex flex-wrap items-end justify-between gap-3">
      <div>
        <h1 className="font-display text-xl font-semibold tracking-tight">{title}</h1>
        {subtitle && <p className="mt-0.5 text-xs text-muted">{subtitle}</p>}
      </div>
      {actions && <div className="flex flex-wrap items-center gap-2">{actions}</div>}
    </div>
  );
}
