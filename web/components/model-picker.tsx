"use client";

import { useEffect, useRef, useState } from "react";
import type { Effort, ModelGroup } from "@/lib/api";

export const EFFORT_ORDER: Effort[] = ["baixo", "medio", "alto", "extra", "max"];
export const EFFORT_LABEL: Record<Effort, string> = { baixo: "Baixo", medio: "Médio", alto: "Alto", extra: "Extra", max: "Max" };

/** Nível aceito mais próximo do desejado (empate: o mais baixo). Mesma regra do backend; lá é que vale. */
export function nearestEffort(wanted: Effort | null, supported: Effort[]): Effort | null {
  if (!wanted || supported.length === 0) return null;
  const w = EFFORT_ORDER.indexOf(wanted);
  let best: Effort | null = null;
  let dist = Infinity;
  for (const s of supported) {
    const d = Math.abs(EFFORT_ORDER.indexOf(s) - w);
    if (d < dist) { best = s; dist = d; }
  }
  return best;
}

/** Aviso de ajuste automático do esforço ao trocar de modelo (null se não mudou). */
export function adjustNote(before: Effort | null, after: Effort | null, supported: Effort[]): string | null {
  if (!before || before === after) return null;
  if (supported.length === 0) return `Este modelo não tem ajuste de esforço (era ${EFFORT_LABEL[before]}).`;
  return `Esforço ${EFFORT_LABEL[before]} não é aceito neste modelo; usando ${after ? EFFORT_LABEL[after] : "o padrão"}.`;
}

export function effortsOf(groups: ModelGroup[], alias: string): Effort[] {
  for (const g of groups) for (const m of g.models) if (m.alias === alias) return m.efforts;
  return [];
}

type Props = {
  groups: ModelGroup[];
  alias: string;
  /** Nome do modelo atual quando ele não está na lista (ex.: versão antiga). */
  label?: string;
  effort: Effort | null;
  efforts: Effort[];
  disabled?: boolean;
  onModel: (alias: string) => void;
  onEffort: (effort: Effort) => void;
};

/** Modelo (agrupado por provedor) + esforço. Níveis que o modelo não aceita ficam desabilitados, com a explicação. */
export function ModelControls({ groups, alias, label, effort, efforts, disabled, onModel, onEffort }: Props) {
  const known = groups.some((g) => g.models.some((m) => m.alias === alias));
  return (
    <div className="space-y-2.5">
      <label className="block text-xs text-muted">
        Modelo
        <select value={alias} disabled={disabled} onChange={(e) => onModel(e.target.value)} aria-label="Modelo"
          className="mt-1 block w-full rounded-lg border border-line bg-ground px-2 py-1.5 text-sm text-ink">
          {!known && <option value={alias}>{label ?? alias}</option>}
          {groups.map((g) => (
            <optgroup key={g.provider} label={g.enabled ? g.label : `${g.label} — ${g.hint ?? "configure a chave"}`}>
              {g.enabled
                ? g.models.map((m) => <option key={m.alias} value={m.alias}>{m.label}</option>)
                : <option disabled value={`${g.provider}:sem-chave`}>Configure a chave em Configurações → Chaves de IA</option>}
            </optgroup>
          ))}
        </select>
      </label>
      {efforts.length > 0 && (
        <div>
          <p className="mb-1 text-xs text-muted">Esforço</p>
          <div className="flex flex-wrap gap-1" role="radiogroup" aria-label="Esforço">
            {EFFORT_ORDER.map((e) => {
              const ok = efforts.includes(e);
              const on = effort === e;
              return (
                <button key={e} type="button" role="radio" aria-checked={on} disabled={disabled || !ok}
                  title={ok ? undefined : `Este modelo não aceita o esforço ${EFFORT_LABEL[e]}`}
                  onClick={() => onEffort(e)}
                  className={`min-w-[3.25rem] flex-1 rounded-lg border px-2 py-1 text-xs transition disabled:cursor-not-allowed disabled:opacity-40 ${
                    on ? "border-accent bg-accent-soft text-accent" : "border-line text-ink hover:bg-raised"
                  }`}>
                  {EFFORT_LABEL[e]}
                </button>
              );
            })}
          </div>
          {(effort === "extra" || effort === "max") && <p className="mt-1 text-[11px] text-faint">Gasta mais tokens e demora mais.</p>}
        </div>
      )}
    </div>
  );
}

/** Seletor compacto do chat: botão "Modelo · Esforço" que abre os controles. A troca vale só para a conversa aberta. */
export function ModelPopover(props: Props & { note?: string | null }) {
  const { groups, alias, label, effort, efforts, note } = props;
  const [open, setOpen] = useState(false);
  const box = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;
    const away = (e: MouseEvent) => { if (box.current && !box.current.contains(e.target as Node)) setOpen(false); };
    const esc = (e: KeyboardEvent) => { if (e.key === "Escape") setOpen(false); };
    document.addEventListener("mousedown", away);
    document.addEventListener("keydown", esc);
    return () => { document.removeEventListener("mousedown", away); document.removeEventListener("keydown", esc); };
  }, [open]);

  let name = label ?? alias;
  // O provedor ativo aparece junto do modelo (ex.: "Google (Gemini) · gemini-2.5-pro")
  for (const g of groups) for (const m of g.models) if (m.alias === alias) name = `${g.label} · ${m.label}`;
  const text = efforts.length > 0 ? `${name} · ${effort ? EFFORT_LABEL[effort] : "Padrão"}` : name;

  return (
    <div ref={box} className="relative mb-1.5 flex min-w-0 items-center gap-2">
      <button type="button" onClick={() => setOpen((o) => !o)} aria-expanded={open} aria-haspopup="dialog"
        title="Modelo e esforço desta conversa"
        className={`max-w-full truncate rounded-lg border px-2 py-1 text-xs hover:bg-raised ${open ? "border-accent bg-accent-soft text-accent" : "border-line text-muted"}`}>
        {text} <span aria-hidden>▾</span>
      </button>
      {note && <span className="min-w-0 truncate text-[11px] text-warn" title={note}>{note}</span>}
      {open && (
        <div role="dialog" aria-label="Modelo e esforço"
          className="absolute bottom-full left-0 z-30 mb-1 w-72 max-w-[calc(100vw-2rem)] rounded-xl border border-line bg-panel p-3 shadow-lg">
          <ModelControls {...props} />
          <p className="mt-2 text-[11px] text-faint">Vale só para esta conversa. O padrão das novas fica em Configurações → Modelo.</p>
        </div>
      )}
    </div>
  );
}
