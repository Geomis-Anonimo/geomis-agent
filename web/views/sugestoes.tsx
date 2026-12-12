"use client";

import { useCallback, useEffect, useState } from "react";
import { api, fmt } from "@/lib/api";
import { useMe } from "@/lib/me";
import { useShareContext } from "@/lib/workspace";
import { Button, Card, Empty, Notice, ViewHeader, inputCls, useAction } from "@/components/ui";
import { Icon } from "@/components/icons";

type Sugestao = { id: number; autor: string; autorNome: string; texto: string; criadaEm: string; minha: boolean };

const MAX = 4000;

/**
 * Módulo Sugestões (REGRAS.md 20). Usuário: escreve e vê as próprias. Admin: lê as de todos e pode apagar
 * (não escreve). O backend aplica a mesma regra.
 */
export function SugestoesView() {
  const me = useMe();
  const [lista, setLista] = useState<Sugestao[] | null>(null);
  const [texto, setTexto] = useState("");
  const { busy, msg, setMsg, run } = useAction();

  const load = useCallback(async () => setLista(await api<Sugestao[]>("sugestoes")), []);

  useEffect(() => {
    load().catch((e: Error) => setMsg({ kind: "err", text: e.message }));
  }, [load, setMsg]);
  useShareContext("Sugestões", lista?.length ? lista.slice(0, 20).map((s) => `${fmt(s.criadaEm)} ${s.autorNome}: ${s.texto.slice(0, 200)}`).join("\n") : "");

  async function enviar(e: React.FormEvent) {
    e.preventDefault();
    if (!texto.trim()) return;
    await run(async () => {
      await api("sugestoes", { method: "POST", body: JSON.stringify({ texto: texto.trim() }) });
      setTexto("");
      await load();
    }, "Sugestão enviada. Obrigado!");
  }

  async function apagar(s: Sugestao) {
    if (!window.confirm(me?.admin ? `Apagar a sugestão de ${s.autorNome}?` : "Apagar esta sugestão?")) return;
    await run(async () => {
      await api(`sugestoes/${s.id}`, { method: "DELETE" });
      await load();
    });
  }

  const admin = !!me?.admin;

  return (
    <div className="@container space-y-4">
      <ViewHeader
        title="Sugestões"
        subtitle={admin ? "O que os usuários sugeriram. Você só lê e pode apagar." : "Ideias e pedidos para o Geomis. Só você e o admin veem as suas."}
      />
      <Notice msg={msg} onClose={() => setMsg(null)} />

      {me && !admin && (
        <Card title="Nova sugestão">
          <form onSubmit={enviar} className="space-y-2">
            <textarea
              value={texto}
              onChange={(e) => setTexto(e.target.value.slice(0, MAX))}
              rows={4}
              placeholder="O que poderia ser melhor, o que falta, o que deu errado…"
              className={`${inputCls} resize-y`}
              aria-label="Texto da sugestão"
            />
            <div className="flex items-center justify-between gap-3">
              <span className="text-xs text-faint">{texto.length}/{MAX}</span>
              <Button type="submit" disabled={busy || !texto.trim()}>Enviar</Button>
            </div>
          </form>
        </Card>
      )}

      <Card title={admin ? "Sugestões dos usuários" : "Minhas sugestões"}>
        {lista === null ? <p className="text-sm text-muted">Carregando…</p>
          : lista.length === 0 ? <Empty>{admin ? "Nenhuma sugestão por enquanto." : "Você ainda não enviou sugestões."}</Empty>
          : (
            <ul className="divide-y divide-line">
              {lista.map((s) => (
                <li key={s.id} className="flex items-start gap-3 py-3">
                  <div className="min-w-0 flex-1">
                    <p className="text-xs text-muted">{admin ? <span className="font-medium text-ink">{s.autorNome}</span> : null}{admin ? " · " : ""}{fmt(s.criadaEm)}</p>
                    <p className="mt-1 whitespace-pre-wrap break-words text-sm">{s.texto}</p>
                  </div>
                  <button
                    onClick={() => apagar(s)}
                    disabled={busy}
                    className="rounded-md p-1.5 text-faint hover:bg-raised hover:text-danger disabled:opacity-50"
                    aria-label="Apagar sugestão"
                    title="Apagar"
                  >
                    <Icon name="trash" className="h-4 w-4" />
                  </button>
                </li>
              ))}
            </ul>
          )}
      </Card>
    </div>
  );
}
