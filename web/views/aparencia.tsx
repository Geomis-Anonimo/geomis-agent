"use client";

import { useEffect, useRef, useState } from "react";
import { api } from "@/lib/api";
import {
  ACCENTS, BG_DARK, BG_LIGHT, EMPTY_PREFS, applyAppearance, getStoredPrefs, isDefault, isHex, prefersDark, resolve, resolveBg,
  type Prefs,
} from "@/lib/appearance";
import type { Theme } from "@/lib/theme";
import { Badge, Button, inputCls } from "@/components/ui";

/** Bolinha de cor (fundo ou destaque): selecionável por teclado, quebra de linha no celular. */
function Bolinha({ cor, borda, label, ativo, onClick }: { cor: string; borda: string; label: string; ativo: boolean; onClick: () => void }) {
  return (
    <button type="button" role="radio" aria-checked={ativo} aria-label={label} title={label} onClick={onClick}
      className={`h-8 w-8 shrink-0 rounded-full border-2 transition ${ativo ? "ring-2 ring-accent ring-offset-2 ring-offset-panel" : ""}`}
      style={{ backgroundColor: cor, borderColor: borda }} />
  );
}

function Livre({ valor, ativo, label, onChange }: { valor: string; ativo: boolean; label: string; onChange: (v: string) => void }) {
  return (
    <label className={`inline-flex shrink-0 cursor-pointer items-center gap-2 rounded-lg border px-2 py-1 text-xs ${ativo ? "border-accent text-accent" : "border-line text-muted"}`}>
      <input type="color" value={valor} aria-label={label} onChange={(e) => onChange(e.target.value)} className="h-6 w-8 cursor-pointer border-0 bg-transparent p-0" />
      Livre
    </label>
  );
}

export function Cores({ theme }: { theme: Theme }) {
  const [prefs, setPrefs] = useState<Prefs>(EMPTY_PREFS);
  const [escuro, setEscuro] = useState(false); // qual fundo está sendo editado
  const [erro, setErro] = useState("");
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null);

  useEffect(() => {
    setPrefs(getStoredPrefs());
    setEscuro(prefersDark(theme));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  // ao trocar Sistema/Claro/Escuro, passa a editar o fundo do modo que ficou ativo
  useEffect(() => { setEscuro(prefersDark(theme)); }, [theme]);

  function salvar(next: Prefs, agora = false) {
    setPrefs(next);
    applyAppearance(next);
    if (timer.current) clearTimeout(timer.current);
    const enviar = () => api("aparencia", { method: "PUT", body: JSON.stringify(next) }).then(() => setErro(""), (e: Error) => setErro(e.message));
    if (agora) void enviar(); else timer.current = setTimeout(enviar, 500);
  }
  useEffect(() => () => { if (timer.current) clearTimeout(timer.current); }, []);

  const campo = escuro ? "fundoEscuro" : "fundoClaro";
  const valorFundo = prefs[campo];
  const fundos = escuro ? BG_DARK : BG_LIGHT;
  const fundoAtual = resolveBg(valorFundo, escuro);
  const r = resolve(prefs, escuro);
  const destaqueHex = r.vars["--color-accent"];

  return (
    <div className="mt-5 min-w-0 space-y-5 border-t border-line pt-4">
      <section className="min-w-0">
        <div className="mb-2 flex flex-wrap items-center justify-between gap-x-3 gap-y-1">
          <h4 className="text-sm font-medium">Fundo do modo {escuro ? "escuro" : "claro"}</h4>
          <button type="button" className="text-xs text-accent underline underline-offset-2" onClick={() => setEscuro(!escuro)}>
            Editar o fundo do modo {escuro ? "claro" : "escuro"}
          </button>
        </div>
        <div className="flex flex-wrap items-center gap-2.5" role="radiogroup" aria-label="Fundo">
          {fundos.map((f, i) => (
            <Bolinha key={f.id} cor={f.ground} borda={f.line} label={f.label} ativo={valorFundo === f.id || (!valorFundo && i === 0)}
              onClick={() => salvar({ ...prefs, [campo]: i === 0 ? "" : f.id }, true)} />
          ))}
          <Livre valor={isHex(valorFundo) ? valorFundo : fundoAtual.ground} ativo={isHex(valorFundo)} label="Cor de fundo livre"
            onChange={(v) => salvar({ ...prefs, [campo]: v })} />
        </div>
        {isHex(valorFundo) && <p className="mt-1.5 text-[11px] text-faint">Fundo {fundoAtual.dark ? "escuro" : "claro"} detectado; texto e bordas ajustados para dar contraste.</p>}
      </section>

      <section className="min-w-0">
        <h4 className="mb-2 text-sm font-medium">Destaque</h4>
        <div className="flex flex-wrap items-center gap-2.5" role="radiogroup" aria-label="Destaque">
          {ACCENTS.map((a, i) => (
            <Bolinha key={a.id} cor={escuro ? a.dark : a.light} borda={fundoAtual.line} label={a.label} ativo={prefs.destaque === a.id || (!prefs.destaque && i === 0)}
              onClick={() => salvar({ ...prefs, destaque: i === 0 ? "" : a.id }, true)} />
          ))}
          <Livre valor={isHex(prefs.destaque) ? prefs.destaque : destaqueHex} ativo={isHex(prefs.destaque)} label="Cor de destaque livre"
            onChange={(v) => salvar({ ...prefs, destaque: v })} />
        </div>
        {r.notes.accentAdjusted && <p className="mt-1.5 text-[11px] text-warn">Ajustamos o brilho do destaque para ele aparecer bem sobre este fundo.</p>}
        {r.notes.accentNearError && <p className="mt-1.5 text-[11px] text-warn">Esta cor pode confundir com mensagens de erro.</p>}
      </section>

      <section className="min-w-0">
        <h4 className="mb-2 text-sm font-medium">Pré-visualização</h4>
        <div className="min-w-0 overflow-hidden rounded-xl border border-line p-3 text-ink" style={{ ...r.vars, backgroundColor: r.vars["--color-ground"], borderColor: r.vars["--color-line"] } as React.CSSProperties}>
          <div className="min-w-0 space-y-2 rounded-lg border border-line bg-panel p-3">
            <p className="text-sm font-semibold">Título do cartão</p>
            <p className="text-xs text-muted">Texto secundário de exemplo, para ver o contraste.</p>
            <input readOnly tabIndex={-1} aria-label="Campo de exemplo" value="Campo de texto" className={inputCls} style={{ backgroundColor: r.vars["--color-raised"] }} />
            <div className="flex flex-wrap items-center gap-3">
              <span className="inline-flex items-center justify-center rounded-lg bg-accent px-3.5 py-2 text-sm font-medium text-accent-ink">Botão principal</span>
              <span className="text-sm text-accent underline underline-offset-2">Link</span>
              <Badge tone="accent">Badge</Badge>
            </div>
          </div>
        </div>
      </section>

      {erro && <p className="text-xs text-danger">Não salvou no perfil: {erro}</p>}
      <Button variant="outline" size="sm" disabled={isDefault(prefs)} onClick={() => salvar({ ...EMPTY_PREFS }, true)}>Restaurar padrão</Button>
    </div>
  );
}
