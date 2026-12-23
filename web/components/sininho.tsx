"use client";

import { useRouter } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import { api } from "@/lib/api";
import { Button, Empty, Modal } from "./ui";

type Item = { id: number; event: string; title: string; body: string; url: string; createdAt: string; read: boolean };
type Caixa = { naoLidas: number; itens: Item[] };

/** Avisos que saíram por push (REGRAS.md 16). Relê de tempos em tempos, ao voltar para o app e quando chega um push. */
export function useSininho(ativo: boolean) {
  const [caixa, setCaixa] = useState<Caixa>({ naoLidas: 0, itens: [] });
  const [erro, setErro] = useState("");

  const chamar = useCallback(async (path: string, method = "GET") => {
    try {
      setCaixa(await api<Caixa>(path, { method }));
      setErro("");
    } catch (e) {
      setErro(e instanceof Error ? e.message : "Erro inesperado");
    }
  }, []);
  const recarregar = useCallback(() => chamar("notifications/inbox"), [chamar]);

  useEffect(() => {
    if (!ativo) return;
    recarregar();
    const t = window.setInterval(recarregar, 60_000);
    const aoVoltar = () => { if (document.visibilityState === "visible") recarregar(); };
    const aoPush = (e: MessageEvent) => { if (e.data === "geomis:push") recarregar(); };
    const sw = "serviceWorker" in navigator ? navigator.serviceWorker : null;
    document.addEventListener("visibilitychange", aoVoltar);
    sw?.addEventListener("message", aoPush);
    sw?.startMessages();
    return () => {
      window.clearInterval(t);
      document.removeEventListener("visibilitychange", aoVoltar);
      sw?.removeEventListener("message", aoPush);
    };
  }, [ativo, recarregar]);

  return {
    ...caixa,
    erro,
    recarregar,
    lida: (id: number) => chamar(`notifications/inbox/${id}/lida`, "POST"),
    lerTodas: () => chamar("notifications/inbox/lidas", "POST"),
    limpar: () => chamar("notifications/inbox", "DELETE"),
  };
}

const quando = (iso: string) => new Date(iso).toLocaleString("pt-BR", { day: "2-digit", month: "2-digit", hour: "2-digit", minute: "2-digit" });
/** O corpo de alguns avisos repete o título na primeira linha. */
const texto = (i: Item) => (i.body.startsWith(i.title) ? i.body.slice(i.title.length).trim() : i.body);
/** Só caminhos do próprio painel, como no service worker. */
const caminho = (url: string) => (url.startsWith("/") && !url.startsWith("//") && url !== "/" ? url : null);

export function ListaNotificacoes({ sininho, onClose }: { sininho: ReturnType<typeof useSininho>; onClose: () => void }) {
  const router = useRouter();

  return (
    <Modal title="Notificações" onClose={onClose}>
      {sininho.erro && <p className="mb-3 text-sm text-danger">{sininho.erro}</p>}
      {sininho.itens.length === 0 ? (
        <Empty>Nenhuma notificação por aqui.</Empty>
      ) : (
        <>
          <div className="mb-3 flex justify-end gap-2">
            {sininho.naoLidas > 0 && <Button variant="outline" size="sm" onClick={sininho.lerTodas}>Marcar todas como lidas</Button>}
            <Button variant="danger" size="sm" onClick={() => { if (window.confirm("Apagar todas as notificações?")) sininho.limpar(); }}>Limpar</Button>
          </div>
          <ul className="space-y-2">
            {sininho.itens.map((i) => {
              const url = caminho(i.url);
              return (
                <li key={i.id} className={`rounded-lg border border-line p-3 ${i.read ? "" : "bg-accent-soft"}`}>
                  <div className="flex items-start justify-between gap-3">
                    <p className={`min-w-0 break-words text-sm ${i.read ? "" : "font-semibold"}`}>{i.title}</p>
                    <time dateTime={i.createdAt} className="shrink-0 text-[11px] text-faint">{quando(i.createdAt)}</time>
                  </div>
                  {texto(i) && <p className="mt-1 whitespace-pre-wrap break-words text-sm text-muted">{texto(i)}</p>}
                  {(url || !i.read) && (
                    <div className="mt-2 flex gap-3 text-xs">
                      {url && <button className="font-medium text-accent" onClick={() => { sininho.lida(i.id); onClose(); router.push(url); }}>Abrir</button>}
                      {!i.read && <button className="text-muted hover:text-ink" onClick={() => sininho.lida(i.id)}>Marcar como lida</button>}
                    </div>
                  )}
                </li>
              );
            })}
          </ul>
        </>
      )}
    </Modal>
  );
}
