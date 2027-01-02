"use client";

import { useEffect, useState } from "react";
import { api } from "@/lib/api";
import { inputCls } from "@/components/ui";

/** Sites do dono anexados a um pedido de código como material de consulta (REGRAS.md 18.2). */

/** arquivos null = o site inteiro. */
export type SelecaoSite = { site: string; arquivos: string[] | null };
export type Referencia = { site: string; inteiro: boolean; arquivos: { caminho: string; tamanho: number }[] };

const MAX_SITES = 10;
const numero = (n: number) => n.toLocaleString("pt-BR");
const total = (r: Referencia) => r.arquivos.reduce((n, a) => n + a.tamanho, 0);

/** Há site em "escolher arquivos" sem nenhum marcado (não dá para enviar). */
export const selecaoIncompleta = (s: SelecaoSite[]) => s.some((x) => x.arquivos !== null && x.arquivos.length === 0);

/** A seleção de uma fala já enviada, para repetir na próxima (os arquivos são lidos de novo, na versão atual). */
export const selecaoDe = (refs: Referencia[] | undefined): SelecaoSite[] =>
  (refs ?? []).map((r) => ({ site: r.site, arquivos: r.inteiro ? null : r.arquivos.map((a) => a.caminho) }));

export function SitesDeReferencia({ selecao, onChange, disabled }: {
  selecao: SelecaoSite[]; onChange: (s: SelecaoSite[]) => void; disabled?: boolean;
}) {
  const [sites, setSites] = useState<{ slug: string; titulo: string }[] | null>(null);
  const [erro, setErro] = useState(false);

  useEffect(() => { api<{ slug: string; titulo: string }[]>("sites").then(setSites).catch(() => setErro(true)); }, []);

  const livres = (sites ?? []).filter((s) => !selecao.some((x) => x.site === s.slug));
  const trocar = (i: number, s: SelecaoSite) => onChange(selecao.map((x, j) => (j === i ? s : x)));

  return (
    <div className="mt-2">
      <select className={inputCls} value="" aria-label="Sites de referência"
        disabled={disabled || !livres.length || selecao.length >= MAX_SITES}
        onChange={(e) => { if (e.target.value) onChange([...selecao, { site: e.target.value, arquivos: null }]); }}>
        <option value="">
          {erro ? "Não consegui listar os sites" : sites && !sites.length ? "Você ainda não tem sites" : "Sites de referência: adicionar…"}
        </option>
        {livres.map((s) => <option key={s.slug} value={s.slug}>{s.slug} — {s.titulo}</option>)}
      </select>
      {selecao.length > 0 && (
        <ul className="thin-scroll mt-1 max-h-48 space-y-1 overflow-y-auto">
          {selecao.map((s, i) => (
            <SiteEscolhido key={s.site} selecao={s} disabled={disabled} onChange={(n) => trocar(i, n)}
              onRemove={() => onChange(selecao.filter((_, j) => j !== i))} />
          ))}
        </ul>
      )}
    </div>
  );
}

function SiteEscolhido({ selecao, onChange, onRemove, disabled }: {
  selecao: SelecaoSite; onChange: (s: SelecaoSite) => void; onRemove: () => void; disabled?: boolean;
}) {
  const [arquivos, setArquivos] = useState<{ path: string; size: number }[] | null>(null);
  const [erro, setErro] = useState(false);
  const marcados = selecao.arquivos;

  useEffect(() => {
    api<{ path: string; size: number }[]>(`sites/${selecao.site}/files`).then(setArquivos).catch(() => setErro(true));
  }, [selecao.site]);

  // arquivo marcado que não existe mais no site continua na lista, para dar para desmarcar
  const sumidos = arquivos && marcados ? marcados.filter((m) => !arquivos.some((a) => a.path === m)) : [];
  const alternar = (caminho: string) =>
    onChange({ ...selecao, arquivos: marcados?.includes(caminho) ? marcados.filter((m) => m !== caminho) : [...(marcados ?? []), caminho] });

  return (
    <li className="rounded-lg border border-line bg-raised px-2 py-1 text-xs">
      <div className="flex flex-wrap items-center gap-2">
        <span className="font-medium">{selecao.site}</span>
        <label className="flex items-center gap-1 text-muted">
          <input type="checkbox" checked={marcados === null} disabled={disabled}
            onChange={(e) => onChange({ ...selecao, arquivos: e.target.checked ? null : [] })} />
          site inteiro
        </label>
        {marcados !== null && <span className="text-muted">{marcados.length} arquivo(s) marcado(s)</span>}
        <button type="button" aria-label={`Remover ${selecao.site}`} className="ml-auto text-muted hover:text-danger"
          disabled={disabled} onClick={onRemove}>×</button>
      </div>
      {marcados !== null && (
        erro ? <p className="mt-1 text-danger">Não consegui listar os arquivos deste site.</p>
          : !arquivos ? <p className="mt-1 text-muted">Carregando…</p>
          : (
            <ul className="mt-1 space-y-0.5">
              {[...arquivos, ...sumidos.map((path) => ({ path, size: -1 }))].map((a) => (
                <li key={a.path}>
                  <label className="flex items-center gap-1">
                    <input type="checkbox" checked={marcados.includes(a.path)} disabled={disabled} onChange={() => alternar(a.path)} />
                    <span className="break-all">{a.path}</span>
                    <span className="text-muted">({a.size < 0 ? "não existe mais" : numero(a.size)})</span>
                  </label>
                </li>
              ))}
            </ul>
          )
      )}
    </li>
  );
}

/** Na conversa: os sites que foram junto com a fala, com os arquivos e tamanhos da hora do envio. */
export function ReferenciasDaFala({ referencias }: { referencias: Referencia[] }) {
  return (
    <div className="mt-1 space-y-0.5 text-xs opacity-90">
      {referencias.map((r) => (
        <details key={r.site}>
          <summary className="cursor-pointer">
            🗂 {r.site} ({r.inteiro ? "site inteiro" : "escolhidos"}: {r.arquivos.length} arquivo(s), {numero(total(r))} caracteres)
          </summary>
          <ul className="ml-4">
            {r.arquivos.map((a) => <li key={a.caminho} className="break-all">{a.caminho} ({numero(a.tamanho)})</li>)}
          </ul>
        </details>
      ))}
    </div>
  );
}
