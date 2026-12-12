"use client";

import { useEffect, useState } from "react";
import { api, type Pessoa, type Visibility } from "@/lib/api";
import { useMe } from "@/lib/me";

export const VIS_LABEL: Record<Visibility, string> = {
  PRIVADO: "Privado",
  COMPARTILHADO: "Compartilhado",
  PUBLICO: "Público",
};

const VIS_HELP: Record<Visibility, string> = {
  PRIVADO: "Só você vê esta conversa.",
  COMPARTILHADO: "Você e as pessoas escolhidas veem e escrevem aqui.",
  PUBLICO: "Todos os usuários do app veem e escrevem aqui (nunca a internet).",
};

type SharingDto = { visibility: Visibility; emails: string[] };

/** Painel do dono: quem vê e escreve na conversa (REGRAS.md 19.4). */
export function Sharing({ conversation, onClose, onSaved }: {
  conversation: string;
  onClose: () => void;
  onSaved: (v: Visibility) => void;
}) {
  const me = useMe();
  const [vis, setVis] = useState<Visibility>("PRIVADO");
  const [emails, setEmails] = useState<string[]>([]);
  const [pessoas, setPessoas] = useState<Pessoa[] | null>(null);
  const [erro, setErro] = useState<string | null>(null);
  const [salvando, setSalvando] = useState(false);

  useEffect(() => {
    let vivo = true;
    Promise.all([
      api<SharingDto>(`agent/conversations/${encodeURIComponent(conversation)}/sharing`),
      api<Pessoa[]>("pessoas"),
    ])
      .then(([s, p]) => { if (!vivo) return; setVis(s.visibility); setEmails(s.emails); setPessoas(p); })
      .catch((e) => vivo && setErro(e instanceof Error ? e.message : "Não foi possível carregar."));
    return () => { vivo = false; };
  }, [conversation]);

  const outras = (pessoas ?? []).filter((p) => p.email !== me?.email);

  function alternar(email: string) {
    setEmails((l) => (l.includes(email) ? l.filter((e) => e !== email) : [...l, email]));
  }

  async function salvar() {
    setSalvando(true);
    setErro(null);
    try {
      const s = await api<SharingDto>(`agent/conversations/${encodeURIComponent(conversation)}/sharing`, {
        method: "PUT",
        body: JSON.stringify({ visibility: vis, emails: vis === "COMPARTILHADO" ? emails : [] }),
      });
      onSaved(s.visibility);
      onClose();
    } catch (e) {
      setErro(e instanceof Error ? e.message : "Não foi possível salvar.");
    } finally {
      setSalvando(false);
    }
  }

  return (
    <div className="thin-scroll absolute inset-0 z-20 overflow-y-auto bg-panel px-4 py-3" aria-label="Quem vê esta conversa">
      <p className="pb-2 text-[10px] font-semibold uppercase tracking-wider text-faint">Quem vê esta conversa</p>
      {!pessoas && !erro && <p className="text-sm text-muted">Carregando…</p>}
      {pessoas && (
        <>
          <fieldset className="space-y-1">
            {(Object.keys(VIS_LABEL) as Visibility[]).map((v) => (
              <label key={v} className={`flex cursor-pointer gap-2 rounded-md px-2 py-1.5 hover:bg-raised ${vis === v ? "bg-raised" : ""}`}>
                <input type="radio" name="vis" className="mt-0.5" checked={vis === v} onChange={() => setVis(v)} />
                <span className="min-w-0">
                  <span className="block text-sm text-ink">{VIS_LABEL[v]}</span>
                  <span className="block text-xs text-muted">{VIS_HELP[v]}</span>
                </span>
              </label>
            ))}
          </fieldset>
          {vis === "COMPARTILHADO" && (
            <div className="mt-3">
              <p className="px-2 pb-1 text-xs text-muted">Com quem</p>
              {outras.length === 0 && <p className="px-2 text-xs text-faint">Ainda não há outros usuários.</p>}
              <ul className="space-y-0.5">
                {outras.map((p) => (
                  <li key={p.email}>
                    <label className="flex cursor-pointer items-center gap-2 rounded-md px-2 py-1 text-sm hover:bg-raised">
                      <input type="checkbox" checked={emails.includes(p.email)} onChange={() => alternar(p.email)} />
                      <span className="truncate text-ink">{p.nome}</span>
                    </label>
                  </li>
                ))}
              </ul>
            </div>
          )}
        </>
      )}
      {erro && <p className="mt-2 text-xs text-danger">{erro}</p>}
      <div className="mt-4 flex justify-end gap-2">
        <button onClick={onClose} className="rounded-md px-3 py-1.5 text-sm text-muted hover:bg-raised hover:text-ink">Cancelar</button>
        <button
          onClick={salvar}
          disabled={!pessoas || salvando || (vis === "COMPARTILHADO" && emails.length === 0)}
          className="rounded-md bg-accent px-3 py-1.5 text-sm text-accent-ink disabled:opacity-50"
        >
          {salvando ? "Salvando…" : "Salvar"}
        </button>
      </div>
    </div>
  );
}
