"use client";

import { useEffect, useRef, useState } from "react";
import { api, type ChatMessage, type CurrentModel, type ModelOption } from "@/lib/api";
import { useWorkspace } from "@/lib/workspace";
import { Markdown } from "@/lib/markdown";
import { Icon } from "./icons";

/**
 * Chat com o Geomis. O contexto de todos os painéis abertos vai junto automaticamente;
 * o dono pode tirar um painel da próxima mensagem clicando no chip.
 */
export function Chat({ onClose }: { onClose?: () => void }) {
  const { all } = useWorkspace(); // o provider muda a cada atualização de painel: re-renderiza sozinho
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [text, setText] = useState("");
  const [sending, setSending] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [excluded, setExcluded] = useState<Set<string>>(new Set());
  const [models, setModels] = useState<ModelOption[]>([]);
  const [current, setCurrent] = useState<CurrentModel | null>(null);
  const listRef = useRef<HTMLDivElement>(null);

  const contexts = all();

  useEffect(() => {
    api<ChatMessage[]>("agent/messages?limit=60").then(setMessages).catch(() => {});
    api<ModelOption[]>("agent/models").then(setModels).catch(() => {});
    api<CurrentModel>("agent/model").then(setCurrent).catch(() => {});
  }, []);

  useEffect(() => {
    listRef.current?.scrollTo({ top: listRef.current.scrollHeight, behavior: "smooth" });
  }, [messages, sending]);

  async function send(e?: React.FormEvent) {
    e?.preventDefault();
    const t = text.trim();
    if (!t || sending) return;
    setSending(true);
    setError(null);
    setText("");
    const optimistic: ChatMessage = { id: -Date.now(), role: "user", content: t, provider: null, model: null, createdAt: new Date().toISOString() };
    setMessages((m) => [...m, optimistic]);
    try {
      const context = contexts.filter((c) => !excluded.has(c.title));
      const res = await api<{ reply: string }>("agent/chat", { method: "POST", body: JSON.stringify({ text: t, context }) });
      setMessages((m) => [...m, { id: -Date.now() - 1, role: "assistant", content: res.reply, provider: null, model: null, createdAt: new Date().toISOString() }]);
      setExcluded(new Set());
      api<CurrentModel>("agent/model").then(setCurrent).catch(() => {});
    } catch (err) {
      setError((err as Error).message);
      setText(t);
      setMessages((m) => m.filter((x) => x.id !== optimistic.id));
    } finally {
      setSending(false);
    }
  }

  async function changeModel(alias: string) {
    try {
      setCurrent(await api<CurrentModel>("agent/model", { method: "PUT", body: JSON.stringify({ model: alias }) }));
    } catch (err) {
      setError((err as Error).message);
    }
  }

  async function reset() {
    await api("agent/reset", { method: "POST" }).catch(() => {});
    setMessages((m) => [...m, { id: -Date.now(), role: "assistant", content: "— Conversa reiniciada. O histórico fica guardado, mas sai do contexto. —", provider: null, model: null, createdAt: new Date().toISOString() }]);
  }

  return (
    <div className="flex h-full min-h-0 flex-col bg-panel">
      <header className="flex items-center gap-2 border-b border-line px-3 py-2">
        <Icon name="chat" className="h-4 w-4 text-accent" />
        <span className="text-sm font-semibold">Geomis</span>
        <select
          value={current?.alias ?? ""}
          onChange={(e) => changeModel(e.target.value)}
          className="ml-auto max-w-36 truncate rounded-md border border-line bg-ground px-1.5 py-1 text-xs"
          aria-label="Modelo"
        >
          {current && !models.some((m) => m.alias === current.alias) && <option value={current.alias}>{current.alias}</option>}
          {models.map((m) => <option key={m.alias} value={m.alias}>{m.label}</option>)}
        </select>
        <button onClick={reset} className="rounded-md px-1.5 py-1 text-xs text-muted hover:bg-raised hover:text-ink" title="Nova conversa">Nova</button>
        {onClose && (
          <button onClick={onClose} className="rounded-md p-1 text-muted hover:bg-raised hover:text-ink" aria-label="Fechar chat">
            <Icon name="close" />
          </button>
        )}
      </header>

      <div ref={listRef} className="thin-scroll min-h-0 flex-1 space-y-3 overflow-y-auto px-3 py-4">
        {messages.length === 0 && (
          <div className="mx-auto mt-8 max-w-xs text-center text-sm text-faint">
            Pergunte ou peça algo. O que está aberto nos painéis vai junto como contexto.
          </div>
        )}
        {messages.map((m) => (
          <div key={m.id} className={m.role === "user" ? "flex justify-end" : "flex"}>
            <div
              className={`max-w-[88%] rounded-2xl px-3 py-2 text-sm ${
                m.role === "user" ? "whitespace-pre-wrap rounded-br-md bg-accent text-accent-ink" : "rounded-bl-md border border-line bg-raised"
              }`}
            >
              {m.role === "user" ? m.content : <Markdown source={m.content} />}
            </div>
          </div>
        ))}
        {sending && (
          <div className="flex">
            <div className="rounded-2xl rounded-bl-md border border-line bg-raised px-3 py-2 text-sm text-muted">
              <span className="inline-flex gap-1">
                <span className="h-1.5 w-1.5 animate-bounce rounded-full bg-muted" />
                <span className="h-1.5 w-1.5 animate-bounce rounded-full bg-muted [animation-delay:120ms]" />
                <span className="h-1.5 w-1.5 animate-bounce rounded-full bg-muted [animation-delay:240ms]" />
              </span>
            </div>
          </div>
        )}
      </div>

      <form onSubmit={send} className="border-t border-line p-3">
        {contexts.length > 0 && (
          <div className="mb-2 flex flex-wrap gap-1.5" aria-label="Contexto enviado">
            {contexts.map((c) => {
              const off = excluded.has(c.title);
              return (
                <button
                  type="button"
                  key={c.title}
                  onClick={() => setExcluded((s) => { const n = new Set(s); if (off) n.delete(c.title); else n.add(c.title); return n; })}
                  className={`max-w-full truncate rounded-full border px-2 py-0.5 text-[11px] transition ${
                    off ? "border-line text-faint line-through" : "border-accent/40 bg-accent-soft text-accent"
                  }`}
                  title={off ? "Fora do contexto (clique para incluir)" : "No contexto (clique para tirar)"}
                >
                  {c.title}
                </button>
              );
            })}
          </div>
        )}
        {error && <p className="mb-2 text-xs text-danger">{error}</p>}
        <div className="flex items-end gap-2 rounded-xl border border-line bg-ground px-2 py-1.5 focus-within:border-accent">
          <textarea
            value={text}
            onChange={(e) => setText(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Enter" && !e.shiftKey && !e.nativeEvent.isComposing) send(e);
            }}
            rows={Math.min(6, Math.max(1, text.split("\n").length))}
            maxLength={8000}
            placeholder="Mensagem para o Geomis…"
            className="min-h-6 flex-1 resize-none bg-transparent py-1 text-base outline-none md:text-sm"
          />
          <button type="submit" disabled={!text.trim() || sending} className="rounded-lg bg-accent p-1.5 text-accent-ink disabled:opacity-40" aria-label="Enviar">
            <Icon name="send" />
          </button>
        </div>
        <p className="mt-1 text-[10px] text-faint">Enter envia · Shift+Enter quebra linha · ações sensíveis pedem sua aprovação</p>
      </form>
    </div>
  );
}
