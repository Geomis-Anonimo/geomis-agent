"use client";

import { useCallback, useEffect, useLayoutEffect, useRef, useState } from "react";
import { api, ApiError, type ChatMessage, type Conversation, type CurrentModel, type Effort, type ModelGroup } from "@/lib/api";
import { ModelPopover } from "./model-picker";
import { Sharing, VIS_LABEL } from "./sharing";
import { loadLocal, saveLocal, useWorkspace } from "@/lib/workspace";
import { Markdown } from "@/lib/markdown";
import { Icon } from "./icons";
import { Button } from "./ui";
import { decidirSeguir, distanciaDoFim } from "@/lib/chat-scroll";
import { followTurn } from "@/lib/follow-turn";
import { applyEvent, emptyTurn, parseSteps, stepIcon, type TurnItem, type TurnView } from "@/lib/turn";

/** Conversa aberta, compartilhada entre os chats da página (mesa e painéis) e entre recarregamentos. */
const ACTIVE_KEY = "geomis_chat_conversation";
const ACTIVE_EVENT = "geomis:chat-conversation";

function readActive(): string | null {
  try {
    return localStorage.getItem(ACTIVE_KEY);
  } catch {
    return null;
  }
}

function announceActive(id: string) {
  try {
    localStorage.setItem(ACTIVE_KEY, id);
  } catch {}
  window.dispatchEvent(new CustomEvent<string>(ACTIVE_EVENT, { detail: id }));
}

/** Copia o texto da mensagem; aparece ao passar o mouse (sempre visível em telas de toque). */
function CopyButton({ text, mine }: { text: string; mine: boolean }) {
  const [done, setDone] = useState(false);
  async function copy() {
    try {
      await navigator.clipboard.writeText(text);
      setDone(true);
      setTimeout(() => setDone(false), 1500);
    } catch {}
  }
  return (
    <button
      type="button"
      onClick={copy}
      className={`absolute -bottom-2 ${mine ? "right-2" : "left-2"} rounded-md border border-line bg-panel p-1 text-muted opacity-100 shadow-sm hover:text-ink focus:opacity-100 md:opacity-0 md:group-hover/msg:opacity-100`}
      aria-label={done ? "Copiado" : "Copiar mensagem"}
      title={done ? "Copiado!" : "Copiar mensagem"}
    >
      <Icon name={done ? "check" : "copy"} className="h-3 w-3" />
    </button>
  );
}

/** Mensagem marcada (responder): vai ao agente como contexto, antes do texto do dono. */
const QUOTE_RE = /^<mensagem_marcada>\n([\s\S]*?)\n<\/mensagem_marcada>\n([\s\S]*)$/;
const MAX_QUOTE = 1500;

/** Texto da mensagem sem a marcação de resposta que ela mesma carrega (não encadeia marcações). */
function plainBody(content: string): string {
  const m = QUOTE_RE.exec(content);
  return (m ? m[2] : content).trim();
}

/** Rótulo curto de quem escreveu, para a faixa "respondendo a". */
type Reply = { text: string; author: string };

/** Três pontinhos (desktop) com a ação "Responder". */
function MoreMenu({ mine, onReply }: { mine: boolean; onReply: () => void }) {
  const [open, setOpen] = useState(false);
  useEffect(() => {
    if (!open) return;
    const close = () => setOpen(false);
    const onKey = (e: KeyboardEvent) => { if (e.key === "Escape") setOpen(false); };
    window.addEventListener("click", close);
    window.addEventListener("keydown", onKey);
    return () => { window.removeEventListener("click", close); window.removeEventListener("keydown", onKey); };
  }, [open]);
  return (
    <div className={`absolute -top-2 ${mine ? "left-2" : "right-2"} hidden md:block ${open ? "" : "md:opacity-0 md:group-hover/msg:opacity-100 md:focus-within:opacity-100"}`}>
      <button
        type="button"
        onClick={(e) => { e.stopPropagation(); setOpen((o) => !o); }}
        className="rounded-md border border-line bg-panel p-1 text-muted shadow-sm hover:text-ink"
        aria-label="Mais ações da mensagem" aria-haspopup="menu" aria-expanded={open} title="Mais ações"
      >
        <Icon name="more" className="h-3 w-3" />
      </button>
      {open && (
        <div role="menu" className={`absolute top-6 z-20 min-w-28 rounded-lg border border-line bg-panel py-1 shadow-lg ${mine ? "left-0" : "right-0"}`}>
          <button type="button" role="menuitem" onClick={() => { setOpen(false); onReply(); }}
            className="flex w-full items-center gap-2 px-3 py-1.5 text-left text-xs text-ink hover:bg-raised">
            <Icon name="reply" className="h-3.5 w-3.5" /> Responder
          </button>
        </div>
      )}
    </div>
  );
}

/** Celular: deslizar a mensagem para o lado marca ela (como no WhatsApp). */
function useSwipeReply(onReply: () => void) {
  const start = useRef<{ x: number; y: number } | null>(null);
  const el = useRef<HTMLDivElement>(null);
  const SWIPE = 56;
  function move(x: number) {
    if (el.current) el.current.style.transform = x ? `translateX(${x}px)` : "";
  }
  return {
    ref: el,
    onTouchStart: (e: React.TouchEvent) => {
      const t = e.touches[0];
      start.current = { x: t.clientX, y: t.clientY };
    },
    onTouchMove: (e: React.TouchEvent) => {
      if (!start.current) return;
      const t = e.touches[0];
      const dx = t.clientX - start.current.x;
      const dy = Math.abs(t.clientY - start.current.y);
      if (dy > 24 && dy > Math.abs(dx)) { start.current = null; move(0); return; } // rolagem vertical
      move(dx > 0 ? Math.min(dx, 80) : 0);
    },
    onTouchEnd: (e: React.TouchEvent) => {
      const s = start.current;
      start.current = null;
      move(0);
      if (!s) return;
      const dx = e.changedTouches[0].clientX - s.x;
      if (dx >= SWIPE) onReply();
    },
    onTouchCancel: () => { start.current = null; move(0); },
  };
}

/** Uma mensagem do chat: balão, copiar, responder (deslizar no celular, três pontinhos no desktop). */
function MessageBubble({ m, mine, tip, bubble, onReply }: {
  m: ChatMessage; mine: boolean; tip: string; bubble: string; onReply: (() => void) | null;
}) {
  const swipe = useSwipeReply(() => onReply?.());
  const quote = m.role === "user" ? QUOTE_RE.exec(m.content) : null;
  const touch = onReply ? { onTouchStart: swipe.onTouchStart, onTouchMove: swipe.onTouchMove, onTouchEnd: swipe.onTouchEnd, onTouchCancel: swipe.onTouchCancel } : {};
  return (
    <div className="group/msg relative">
      {m.role === "assistant" && <StepsFold json={m.steps} />}
      <div ref={swipe.ref} {...touch} className="transition-transform duration-75">
        <div title={tip} className={`rounded-2xl px-3 py-2 text-sm ${bubble}`}>
          {m.role === "assistant" ? <Markdown source={m.content} /> : quote ? (
            <>
              <blockquote className={`mb-1.5 line-clamp-4 whitespace-pre-wrap border-l-2 pl-2 text-xs opacity-80 ${mine ? "border-accent-ink/60" : "border-accent/60"}`}>{quote[1]}</blockquote>
              {quote[2]}
            </>
          ) : m.content}
        </div>
      </div>
      <CopyButton text={m.content} mine={mine} />
      {onReply && <MoreMenu mine={mine} onReply={onReply} />}
    </div>
  );
}

/** Linhas de etapa: 🔧 em andamento (atualiza ao vivo), ✅ concluída, ⚠️ com erro; o texto entre elas aparece na hora. */
function StepLine({ item }: { item: Extract<TurnItem, { kind: "step" }> }) {
  return (
    <p className={`flex items-baseline gap-1.5 text-xs ${item.state === "erro" ? "text-warn" : "text-muted"}`}>
      <span aria-hidden>{stepIcon(item.state)}</span>
      <span className="min-w-0 break-words">{item.label || "Etapa"}</span>
      {item.state === "start" && <span className="sr-only">em andamento</span>}
    </p>
  );
}

function Typing() {
  return (
    <span className="inline-flex gap-1" role="status" aria-label="Digitando">
      <span className="h-1.5 w-1.5 animate-bounce rounded-full bg-muted" />
      <span className="h-1.5 w-1.5 animate-bounce rounded-full bg-muted [animation-delay:120ms]" />
      <span className="h-1.5 w-1.5 animate-bounce rounded-full bg-muted [animation-delay:240ms]" />
    </span>
  );
}

/** Resposta em andamento: etapas e texto na ordem em que chegam; os três pontinhos só enquanto não veio nada. */
function LiveReply({ view }: { view: TurnView }) {
  return (
    <div className="flex">
      <div className="min-w-0 max-w-full space-y-1.5 rounded-2xl rounded-bl-md border border-line bg-raised px-3 py-2 text-sm">
        {view.items.length === 0 && <Typing />}
        {view.items.map((it, n) => it.kind === "step"
          ? <StepLine key={`s${it.id}`} item={it} />
          : it.text.trim() ? <Markdown key={`t${n}`} source={it.text} /> : null)}
      </div>
    </div>
  );
}

/** Depois de terminar: as etapas ficam recolhidas em "Ver etapas (N)" acima da resposta. */
function StepsFold({ json }: { json: string | null | undefined }) {
  const items = parseSteps(json);
  const n = items.filter((i) => i.kind === "step").length;
  if (n === 0) return null;
  return (
    <details className="mb-1 rounded-lg border border-line bg-panel px-2 py-1">
      <summary className="cursor-pointer text-xs text-muted">Ver etapas ({n})</summary>
      <div className="mt-1 space-y-1">
        {items.map((it, i) => it.kind === "step"
          ? <StepLine key={`s${it.id}`} item={it} />
          : it.text.trim() ? <div key={`t${i}`} className="text-xs text-muted"><Markdown source={it.text} /></div> : null)}
      </div>
    </details>
  );
}

/** "agora", "há 5 min", "14:32", "ontem", "12/11". */
function when(iso: string | null): string {
  if (!iso) return "";
  const d = new Date(iso);
  const now = new Date();
  const min = Math.round((now.getTime() - d.getTime()) / 60000);
  if (min < 1) return "agora";
  if (min < 60) return `há ${min} min`;
  const day = (x: Date) => new Date(x.getFullYear(), x.getMonth(), x.getDate()).getTime();
  const diff = Math.round((day(now) - day(d)) / 86400000);
  if (diff === 0) return d.toLocaleTimeString("pt-BR", { hour: "2-digit", minute: "2-digit" });
  if (diff === 1) return "ontem";
  return d.toLocaleDateString("pt-BR", { day: "2-digit", month: "2-digit", ...(d.getFullYear() !== now.getFullYear() ? { year: "2-digit" } : {}) });
}

/** /apenas-comentario <texto>: fica na conversa, em outra cor; o agente nunca lê (REGRAS.md 19.4). */
const COMMENT_RE = /^\s*\/apenas-comentario(?=\s|$)([\s\S]*)$/i;

type Attached = { id: string; name: string; chars: number; preview: string };
const MAX_ATTACHMENTS = 5;
const MAX_ATTACHMENT_BYTES = 7 * 1024 * 1024;
const ACCEPT = ".txt,.md,.pdf,.vtt,.srt,.csv,.json,.log";
const ACCEPT_EXT = /\.(txt|md|markdown|pdf|vtt|srt|csv|json|log|ya?ml|xml|html)$/i;

/** Imagem do chat (REGRAS.md 13.2.3): JPEG, PNG, GIF ou WebP, até 5 por mensagem e 5 MB cada. */
type Pic = { id: string; name: string; url: string };
const MAX_IMAGES = 5;
const MAX_IMAGE_BYTES = 5 * 1024 * 1024;
const IMAGE_TYPES = ["image/jpeg", "image/png", "image/gif", "image/webp"];
/** Fotos grandes (celular) são reduzidas aqui antes de subir: lado maior até 2048 px, JPEG. GIF fica como está (animação). */
const RESIZE_ABOVE_BYTES = 1.5 * 1024 * 1024;
const MAX_SIDE = 2048;

async function shrinkImage(f: File): Promise<File> {
  if (f.type === "image/gif") return f;
  try {
    const bmp = await createImageBitmap(f);
    const scale = Math.min(1, MAX_SIDE / Math.max(bmp.width, bmp.height));
    if (scale === 1 && f.size <= RESIZE_ABOVE_BYTES) { bmp.close(); return f; }
    const canvas = document.createElement("canvas");
    canvas.width = Math.round(bmp.width * scale);
    canvas.height = Math.round(bmp.height * scale);
    const ctx = canvas.getContext("2d");
    if (!ctx) { bmp.close(); return f; }
    ctx.fillStyle = "#fff"; // PNG com fundo transparente vira branco no JPEG
    ctx.fillRect(0, 0, canvas.width, canvas.height);
    ctx.drawImage(bmp, 0, 0, canvas.width, canvas.height);
    bmp.close();
    const blob = await new Promise<Blob | null>((ok) => canvas.toBlob(ok, "image/jpeg", 0.85));
    if (!blob || blob.size >= f.size) return f;
    return new File([blob], f.name.replace(/\.[^.]+$/, "") + ".jpg", { type: "image/jpeg" });
  } catch {
    return f; // o navegador não abriu a imagem: o backend confere o formato de qualquer jeito
  }
}

function toBase64(f: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const r = new FileReader();
    r.onload = () => resolve(String(r.result).replace(/^data:[^,]*,/, ""));
    r.onerror = () => reject(new Error("Não consegui ler o arquivo."));
    r.readAsDataURL(f);
  });
}

/**
 * Chat com o Geomis. O contexto de todos os painéis abertos vai junto automaticamente;
 * o dono pode tirar um painel da próxima mensagem clicando no chip.
 * "Nova" começa outra conversa; "Recentes" lista as anteriores para continuar de onde parou.
 */
export function Chat({ onClose }: { onClose?: () => void }) {
  const { all } = useWorkspace(); // o provider muda a cada atualização de painel: re-renderiza sozinho
  const [conversation, setConversation] = useState<string | null>(null);
  const [conv, setConv] = useState<Conversation | null>(null);
  const [showSharing, setShowSharing] = useState(false);
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [loading, setLoading] = useState(true);
  const [text, setText] = useState("");
  /** Conversas aguardando resposta (várias ao mesmo tempo): trocar de conversa não espera nem cancela a outra. */
  const [pending, setPending] = useState<Record<string, { typed: string }>>({});
  /** Resposta ao vivo de cada conversa (texto e etapas já recebidos). Cada conversa tem o próprio acompanhamento. */
  const [live, setLive] = useState<Record<string, TurnView>>({});
  const followers = useRef(new Map<string, AbortController>());
  const typedRef = useRef(new Map<string, string>());
  const sending = conversation != null && (pending[conversation] != null || live[conversation] != null);
  const convRef = useRef<string | null>(null);
  convRef.current = conversation;
  const [error, setError] = useState<string | null>(null);
  const [excluded, setExcluded] = useState<Set<string>>(new Set());
  const [attachments, setAttachments] = useState<Attached[]>([]);
  const [uploading, setUploading] = useState(0);
  const [pics, setPics] = useState<Pic[]>([]);
  const [uploadingPics, setUploadingPics] = useState(0);
  const [zoomPic, setZoomPic] = useState<Pic | null>(null);
  const fileRef = useRef<HTMLInputElement>(null);
  const picRef = useRef<HTMLInputElement>(null);
  const inputRef = useRef<HTMLTextAreaElement>(null);
  const [expanded, setExpanded] = useState(false);
  const [wide, setWide] = useState(false); // chat expandido no centro da tela (só desktop; o CSS ignora abaixo de 768px)
  const [reply, setReply] = useState<Reply | null>(null);
  const [away, setAway] = useState(false); // subiu a conversa: mostra o botão "ir para as recentes"
  const [novo, setNovo] = useState(false); // chegou conteúdo enquanto o dono lê mais acima: botão "Nova resposta"
  const seguindo = useRef(true); // o chat acompanha o final; só o gesto do dono desliga
  const gesto = useRef(false); // o dono está rolando (roda, toque, teclado, barra)
  const gestoTimer = useRef<ReturnType<typeof setTimeout> | null>(null);

  // A caixa cresce com o texto (até 40% da altura da tela; 70% quando ampliada) e volta ao tamanho ao enviar.
  useEffect(() => {
    const el = inputRef.current;
    if (!el) return;
    el.style.height = "auto";
    el.style.height = `${el.scrollHeight}px`;
  }, [text, expanded]);
  const [models, setModels] = useState<ModelGroup[]>([]);
  const [current, setCurrent] = useState<CurrentModel | null>(null);
  const [showRecent, setShowRecent] = useState(false);
  const [recentTick, setRecentTick] = useState(0); // muda quando uma resposta termina: relê os Recentes
  const [recent, setRecent] = useState<Conversation[] | null>(null);
  /** Quantas conversas recentes mostrar: 10, e "Ver mais 10" a cada clique (o servidor só devolve essas). */
  const [recentLimit, setRecentLimit] = useState(10);
  const [verArquivadas, setVerArquivadas] = useState(false); // aba da lista: Recentes ou Arquivadas
  const [excluindo, setExcluindo] = useState<Conversation | null>(null); // confirmação da exclusão definitiva
  const listRef = useRef<HTMLDivElement>(null);
  const wanted = useRef<string | null>(null); // evita que uma resposta antiga sobrescreva a conversa escolhida depois

  const contexts = all();

  /**
   * Acompanha a resposta de uma conversa (stream; reconecta sozinho; polling em último caso). Soltar o acompanhamento
   * (trocar de conversa, fechar a aba) nunca interrompe a geração: ela é do backend.
   */
  const follow = useCallback((convId: string) => {
    followers.current.get(convId)?.abort();
    const ctl = new AbortController();
    followers.current.set(convId, ctl);
    setLive((l) => ({ ...l, [convId]: emptyTurn })); // reconecta do zero (after=0): o servidor reenvia tudo, nada duplica
    let finalReply: string | null = null;
    followTurn(convId, 0, (ev) => {
      setLive((l) => (l[convId] ? { ...l, [convId]: applyEvent(l[convId], ev) } : l));
      if (ev.type === "done") finalReply = ev.text ?? "";
    }, ctl.signal).then(async (result) => {
      if (result === "aborted" || followers.current.get(convId) !== ctl) return;
      followers.current.delete(convId);
      // Terminou (ou não há mais nada rodando): a resposta está no banco; relê e tira o "digitando"
      if (convRef.current === convId) {
        try {
          setMessages(await api<ChatMessage[]>(`agent/conversations/${convId}/messages?limit=200`));
        } catch {
          if (finalReply) {
            const content = finalReply;
            setMessages((m) => [...m, { id: -Date.now() - 1, role: "assistant", content, provider: null, model: null, createdAt: new Date().toISOString() }]);
          }
        }
        if (result === "lost") setError("Perdi a conexão com o servidor. Recarregue a página para ver a resposta.");
        api<CurrentModel>(`agent/conversations/${convId}/model`).then((cm) => { if (convRef.current === convId) setCurrent(cm); }).catch(() => {});
      }
      setLive((l) => { const n = { ...l }; delete n[convId]; return n; });
      setRecentTick((n) => n + 1);
    });
  }, []);

  /** Abre uma conversa (null = a mais recente). Id inválido ou apagado cai na mais recente. */
  const open = useCallback(async (id: string | null, announce = true) => {
    wanted.current = id;
    // Trocar de conversa só solta o acompanhamento desta tela; a geração segue no servidor e o stream das outras não é tocado
    followers.current.forEach((ctl) => ctl.abort());
    followers.current.clear();
    setLive({});
    setLoading(true);
    setError(null);
    try {
      let conv: Conversation;
      try {
        conv = await api<Conversation>(id ? `agent/conversations/${id}` : "agent/conversations/current");
      } catch (e) {
        if (!id || !(e instanceof ApiError) || e.status !== 404) throw e;
        conv = await api<Conversation>("agent/conversations/current");
      }
      // O turno vem antes das mensagens: se terminou, as mensagens já têm a resposta; se roda, o painel acompanha
      const turn = await api<{ status: string; lastSeq: number }>(`agent/conversations/${conv.id}/turn`).catch(() => null);
      const [msgs, model] = await Promise.all([
        api<ChatMessage[]>(`agent/conversations/${conv.id}/messages?limit=200`),
        api<CurrentModel>(`agent/conversations/${conv.id}/model`),
      ]);
      if (wanted.current !== id) return;
      setConversation(conv.id);
      setConv(conv);
      setShowSharing(false);
      seguindo.current = true; // abrir/trocar de conversa começa no final
      setNovo(false);
      setAway(false);
      setMessages(msgs);
      setCurrent(model);
      setExcluded(new Set());
      setReply(null);
      if (announce) announceActive(conv.id);
      // Resposta ainda em andamento (ex.: trocou de conversa e voltou): reconecta e mostra o que já foi gerado
      if (turn?.status === "running") follow(conv.id);
    } catch (e) {
      if (wanted.current === id) setError((e as Error).message);
    } finally {
      if (wanted.current === id) setLoading(false);
    }
  }, [follow]);

  useEffect(() => {
    open(readActive(), false);
    api<ModelGroup[]>("agent/models").then(setModels).catch(() => {});
  }, [open]);

  // Outro chat da página trocou de conversa: acompanha
  useEffect(() => {
    function onChange(e: Event) {
      const id = (e as CustomEvent<string>).detail;
      if (id && id !== conversation) open(id, false);
    }
    window.addEventListener(ACTIVE_EVENT, onChange);
    return () => window.removeEventListener(ACTIVE_EVENT, onChange);
  }, [conversation, open]);

  // Acompanha o final só se o dono está no final; senão a posição fica parada e aparece "Nova resposta"
  useLayoutEffect(() => {
    const el = listRef.current;
    if (!el) return;
    if (seguindo.current) el.scrollTop = el.scrollHeight;
    else setNovo(true);
  }, [messages, sending, live]);

  function marcarGesto(ms: number) {
    gesto.current = true;
    if (gestoTimer.current) clearTimeout(gestoTimer.current);
    gestoTimer.current = setTimeout(() => { gesto.current = false; }, ms);
  }
  function segurarGesto() {
    gesto.current = true;
    if (gestoTimer.current) clearTimeout(gestoTimer.current);
  }
  function onListWheel(e: React.WheelEvent) { if (e.deltaY < 0) marcarGesto(250); }
  function onListKey(e: React.KeyboardEvent) {
    if (["ArrowUp", "PageUp", "Home"].includes(e.key) || (e.key === " " && e.shiftKey)) marcarGesto(250);
  }

  function onListScroll() {
    const el = listRef.current;
    if (!el) return;
    seguindo.current = decidirSeguir(seguindo.current, el, gesto.current);
    if (seguindo.current) setNovo(false);
    setAway(distanciaDoFim(el) > 160);
  }

  function goToLatest() {
    const el = listRef.current;
    seguindo.current = true;
    setNovo(false);
    setAway(false);
    el?.scrollTo({ top: el.scrollHeight });
  }

  function replyTo(m: ChatMessage, author: string) {
    const body = plainBody(m.content);
    if (!body) return;
    setReply({ text: body.length > MAX_QUOTE ? `${body.slice(0, MAX_QUOTE)}…` : body, author });
    inputRef.current?.focus();
  }

  // Pede uma a mais que o limite só para saber se há mais conversas
  const loadRecent = useCallback(() => {
    api<Conversation[]>(`agent/conversations${verArquivadas ? "/archived" : ""}?limit=${recentLimit + 1}`)
      .then(setRecent).catch((e) => setError((e as Error).message));
  }, [recentLimit, verArquivadas]);

  useEffect(() => {
    if (showRecent) loadRecent();
  }, [showRecent, loadRecent, recentTick]);

  // Com a lista aberta e alguma resposta em andamento, relê a cada poucos segundos (mostra quando terminou e o que ficou "nova")
  const anyRunning = (recent ?? []).some((c) => c.running) || Object.keys(live).length > 0;
  useEffect(() => {
    if (!showRecent || !anyRunning) return;
    const t = setInterval(loadRecent, 4000);
    return () => clearInterval(t);
  }, [showRecent, anyRunning, loadRecent]);

  // Fechar a tela só solta os acompanhamentos; as respostas seguem no servidor
  useEffect(() => {
    const map = followers.current;
    return () => { map.forEach((ctl) => ctl.abort()); map.clear(); };
  }, []);

  /** Anexa arquivos (TXT, PDF…): o backend extrai o texto e devolve um id que vai junto da próxima mensagem. */
  async function attach(files: FileList | File[] | null) {
    if (!files) return;
    for (const f of Array.from(files)) {
      if (attachments.length + uploading >= MAX_ATTACHMENTS) { setError(`No máximo ${MAX_ATTACHMENTS} anexos por mensagem.`); break; }
      if (!ACCEPT_EXT.test(f.name)) { setError(`${f.name}: envie TXT ou PDF (também .md, .vtt, .srt, .csv, .json).`); continue; }
      if (f.size > MAX_ATTACHMENT_BYTES) { setError(`${f.name} passa de 7 MB.`); continue; }
      setUploading((n) => n + 1);
      setError(null);
      try {
        const a = await api<Attached>("agent/attachments", {
          method: "POST",
          body: JSON.stringify({ name: f.name, contentBase64: await toBase64(f) }),
        });
        setAttachments((cur) => [...cur, a]);
      } catch (err) {
        setError(`${f.name}: ${(err as Error).message}`);
      } finally {
        setUploading((n) => n - 1);
      }
    }
    if (fileRef.current) fileRef.current.value = "";
  }

  useEffect(() => { setWide(loadLocal("geomis_chat_wide", false)); }, []);
  function toggleWide(v: boolean) { setWide(v); saveLocal("geomis_chat_wide", v); }
  useEffect(() => {
    if (!wide) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key !== "Escape" || e.defaultPrevented || zoomPic || !window.matchMedia("(min-width: 768px)").matches) return;
      toggleWide(false);
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [wide, zoomPic]);

  useEffect(() => {
    if (!zoomPic) return;
    const onKey = (e: KeyboardEvent) => { if (e.key === "Escape") setZoomPic(null); };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [zoomPic]);

  /** Imagens (colar, arrastar ou botão): reduz fotos grandes e sobe; o backend confere o formato pelos bytes. */
  async function attachPics(files: File[]) {
    let count = pics.length + uploadingPics;
    for (const original of files) {
      if (count >= MAX_IMAGES) { setError(`No máximo ${MAX_IMAGES} imagens por mensagem.`); break; }
      if (!IMAGE_TYPES.includes(original.type)) { setError(`${original.name || "Imagem"}: envie JPEG, PNG, GIF ou WebP.`); continue; }
      count++;
      setUploadingPics((n) => n + 1);
      setError(null);
      try {
        const f = await shrinkImage(original);
        if (f.size > MAX_IMAGE_BYTES) throw new Error("passa de 5 MB");
        const name = original.name || "imagem-colada.png";
        const r = await api<{ id: string }>("agent/images", {
          method: "POST",
          body: JSON.stringify({ name, contentBase64: await toBase64(f) }),
        });
        setPics((cur) => [...cur, { id: r.id, name, url: URL.createObjectURL(f) }]);
      } catch (err) {
        count--;
        setError(`${original.name || "Imagem"}: ${(err as Error).message}`);
      } finally {
        setUploadingPics((n) => n - 1);
      }
    }
    if (picRef.current) picRef.current.value = "";
  }

  function dropPic(p: Pic) {
    setZoomPic((z) => (z?.id === p.id ? null : z));
    URL.revokeObjectURL(p.url);
    setPics((cur) => cur.filter((x) => x.id !== p.id));
  }

  /** Ctrl+V / Cmd+V: imagem na área de transferência vira anexo; texto continua colando normalmente. */
  function onPaste(e: React.ClipboardEvent) {
    const files = Array.from(e.clipboardData.files).filter((f) => f.type.startsWith("image/"));
    if (files.length === 0) return;
    e.preventDefault();
    attachPics(files);
  }

  async function send(e?: React.FormEvent) {
    e?.preventDefault();
    const sent = attachments;
    const sentPics = pics;
    const typed = text.trim() || (sent.length ? "Segue o anexo." : sentPics.length ? "Segue a imagem." : "");
    const sentReply = reply && !COMMENT_RE.test(typed) ? reply : null; // comentário não vai ao agente: sem marcação
    const t = sentReply ? `<mensagem_marcada>\n${sentReply.text}\n</mensagem_marcada>\n${typed}` : typed;
    if (!typed || sending || uploading > 0 || uploadingPics > 0 || !conversation) return;
    const convId = conversation;
    setPending((p) => ({ ...p, [convId]: { typed } }));
    setError(null);
    setText("");
    setReply(null);
    setAttachments([]);
    setPics([]);
    const shown = (sent.length ? `${t}\n${sent.map((a) => `\n📎 ${a.name} · ${a.chars} caracteres`).join("")}` : t)
      + sentPics.map((p) => `\n🖼 ${p.name}`).join("");
    const comentario = COMMENT_RE.exec(t);
    const optimistic: ChatMessage = comentario
      ? { id: -Date.now(), role: "comment", content: comentario[1].trim(), provider: null, model: null, createdAt: new Date().toISOString(), mine: true }
      : { id: -Date.now(), role: "user", content: shown, provider: null, model: null, createdAt: new Date().toISOString(), mine: true };
    seguindo.current = true; // quem acabou de escrever volta ao final
    setNovo(false);
    setMessages((m) => [...m, optimistic]);
    typedRef.current.set(convId, typed);
    try {
      const context = contexts.filter((c) => !excluded.has(c.title));
      const res = await api<{ reply: string | null; conversation: string; comment: boolean; started?: boolean }>("agent/chat", {
        method: "POST",
        body: JSON.stringify({ text: t, context, conversation, attachments: sent.map((a) => a.id), images: sentPics.map((p) => p.id) }),
      });
      sentPics.forEach((p) => URL.revokeObjectURL(p.url));
      if (convRef.current === convId) {
        setExcluded(new Set());
        if (res.started) {
          // A resposta roda no servidor: o painel só acompanha (texto e etapas ao vivo) e relê as mensagens no fim
          follow(convId);
        } else {
          try {
            setMessages(await api<ChatMessage[]>(`agent/conversations/${convId}/messages?limit=200`));
          } catch {
            // o comentário já está na tela (otimista); o próximo carregamento traz o definitivo
          }
        }
      }
      if (showRecent) loadRecent();
    } catch (err) {
      // Só mexe na tela se ainda estiver nesta conversa; em outra, a mensagem fica no histórico do servidor
      if (convRef.current === convId) {
        setError((err as Error).message);
        setText((cur) => cur || (text.trim() ? typed : ""));
        setReply((cur) => cur ?? sentReply);
        setAttachments(sent);
        setPics(sentPics);
        setMessages((m) => m.filter((x) => x.id !== optimistic.id));
      }
    } finally {
      setPending((p) => { const n = { ...p }; delete n[convId]; return n; });
    }
  }

  /** Botão "Parar": interrompe a resposta desta conversa (a mensagem enviada volta para a caixa, para corrigir). */
  async function stop() {
    if (!conversation || !sending) return;
    const convId = conversation;
    const typed = pending[convId]?.typed ?? typedRef.current.get(convId) ?? "";
    try {
      const r = await api<{ stopped: boolean }>(`agent/conversations/${convId}/stop`, { method: "POST" });
      if (r.stopped && convRef.current === convId) setText((cur) => cur || typed);
    } catch (err) {
      setError((err as Error).message);
    }
  }

  /** Troca só desta conversa. O backend confere tudo e devolve o esforço já ajustado (com aviso, se mudou). */
  async function changeModel(alias: string) {
    if (!conversation) return;
    try {
      setError(null);
      setCurrent(await api<CurrentModel>(`agent/conversations/${conversation}/model`, { method: "PUT", body: JSON.stringify({ model: alias }) }));
    } catch (err) {
      setError((err as Error).message);
    }
  }

  async function changeEffort(effort: Effort) {
    if (!conversation) return;
    try {
      setError(null);
      setCurrent(await api<CurrentModel>(`agent/conversations/${conversation}/effort`, { method: "PUT", body: JSON.stringify({ effort }) }));
    } catch (err) {
      setError((err as Error).message);
    }
  }

  async function newConversation() {
    try {
      const conv = await api<Conversation>("agent/conversations", { method: "POST" });
      setShowRecent(false);
      await open(conv.id);
    } catch (err) {
      setError((err as Error).message);
    }
  }

  async function pick(id: string) {
    setShowRecent(false);
    if (id !== conversation) await open(id);
  }

  function trocarLista(arquivadas: boolean) {
    if (arquivadas === verArquivadas) return;
    setRecent(null);
    setRecentLimit(10);
    setExcluindo(null);
    setVerArquivadas(arquivadas);
  }

  /** Arquivar tira dos Recentes sem apagar nada; recuperar devolve. */
  async function arquivar(c: Conversation, acao: "archive" | "restore") {
    setExcluindo(null);
    try {
      const nova = await api<Conversation>(`agent/conversations/${c.id}/${acao}`, { method: "POST" });
      setRecent((list) => list?.filter((x) => x.id !== c.id) ?? null);
      if (c.id === conversation) {
        if (acao === "archive") await open(null);
        else setConv(nova);
      }
    } catch (err) {
      setError((err as Error).message);
    }
  }

  /** O dono exclui de vez; quem participa só sai da conversa. */
  async function remove(c: Conversation) {
    setExcluindo(null);
    try {
      if (c.mine) await api(`agent/conversations/${c.id}`, { method: "DELETE" });
      else await api(`agent/conversations/${c.id}/leave`, { method: "POST" });
      setRecent((list) => list?.filter((x) => x.id !== c.id) ?? null);
      if (c.id === conversation) await open(null);
    } catch (err) {
      setError((err as Error).message);
    }
  }

  return (
    <>
    {wide && <div className="fixed inset-0 z-[80] hidden bg-black/60 md:block" onClick={() => toggleWide(false)} aria-hidden="true" />}
    <div className={`flex h-full min-h-0 flex-col bg-panel ${wide ? "md:fixed md:left-1/2 md:top-1/2 md:z-[81] md:h-[94vh] md:w-[78vw] md:max-w-[1100px] md:-translate-x-1/2 md:-translate-y-1/2 md:rounded-xl md:border md:border-line md:shadow-2xl" : ""}`}
      role={wide ? "dialog" : undefined} aria-label={wide ? "Chat expandido" : undefined}>
      <header className="flex items-center gap-1.5 border-b border-line px-3 py-2">
        <Icon name="chat" className="h-4 w-4 text-accent" />
        <span className="text-sm font-semibold">Geomis</span>
        <span className="ml-auto" />
        {conv && (conv.mine ? (
          <button
            onClick={() => { setShowSharing((s) => !s); setShowRecent(false); }}
            className={`rounded-md px-1.5 py-1 text-xs hover:bg-raised hover:text-ink ${showSharing ? "bg-accent-soft text-accent" : "text-muted"}`}
            title="Quem vê esta conversa" aria-expanded={showSharing}
          >
            {VIS_LABEL[conv.visibility]}
          </button>
        ) : (
          <span className="max-w-24 truncate rounded-md px-1.5 py-1 text-xs text-faint" title={`Conversa de ${conv.ownerName ?? "outro usuário"} (${VIS_LABEL[conv.visibility].toLowerCase()})`}>
            de {conv.ownerName ?? "outro usuário"}
          </span>
        ))}
        <button
          onClick={() => { setShowRecent((s) => !s); setShowSharing(false); setRecentLimit(10); setExcluindo(null); trocarLista(false); }}
          className={`rounded-md p-1 hover:bg-raised hover:text-ink ${showRecent ? "bg-accent-soft text-accent" : "text-muted"}`}
          title="Recentes"
          aria-label="Conversas recentes"
          aria-expanded={showRecent}
        >
          <Icon name="history" />
        </button>
        <button onClick={newConversation} className="rounded-md px-1.5 py-1 text-xs text-muted hover:bg-raised hover:text-ink" title="Nova conversa (a resposta em andamento continua)">Nova</button>
        <button onClick={() => toggleWide(!wide)} className="hidden rounded p-1.5 text-muted hover:bg-raised hover:text-ink md:block"
          aria-label={wide ? "Recolher" : "Expandir"} title={wide ? "Recolher" : "Expandir"} aria-pressed={wide}>
          {wide ? "⤡" : "⤢"}
        </button>
        {onClose && (
          <button onClick={onClose} className="rounded-md p-1 text-muted hover:bg-raised hover:text-ink" aria-label="Fechar chat">
            <Icon name="close" />
          </button>
        )}
      </header>

      <div className="relative min-h-0 flex-1">
        {showSharing && conv?.mine && (
          <Sharing
            conversation={conv.id}
            onClose={() => setShowSharing(false)}
            onSaved={(visibility) => setConv((c) => (c ? { ...c, visibility } : c))}
          />
        )}
        {showRecent && (
          <div className="thin-scroll absolute inset-0 z-10 overflow-y-auto bg-panel px-2 py-3" aria-label="Conversas recentes">
            <div className="flex gap-1 px-1 pb-2" role="tablist" aria-label="Lista de conversas">
              {([false, true] as const).map((arq) => (
                <button key={String(arq)} role="tab" aria-selected={verArquivadas === arq} onClick={() => trocarLista(arq)}
                  className={`rounded-md px-2 py-1 text-[10px] font-semibold uppercase tracking-wider ${verArquivadas === arq ? "bg-accent-soft text-accent" : "text-faint hover:bg-raised"}`}>
                  {arq ? "Arquivadas" : "Recentes"}
                </button>
              ))}
            </div>
            {recent === null && <p className="px-2 text-sm text-faint">Carregando…</p>}
            {recent?.length === 0 && <p className="px-2 text-sm text-faint">{verArquivadas ? "Nenhuma conversa arquivada." : "Nenhuma conversa ainda."}</p>}
            <ul className="space-y-0.5">
              {recent?.slice(0, recentLimit).map((c) => (
                <li key={c.id} className="group flex flex-wrap items-center gap-1">
                  <button
                    onClick={() => pick(c.id)}
                    aria-current={c.id === conversation ? "true" : undefined}
                    className={`flex min-w-0 flex-1 items-baseline gap-2 rounded-lg px-2 py-2 text-left text-sm transition ${
                      c.id === conversation ? "bg-accent-soft text-accent" : "text-ink hover:bg-raised"
                    }`}
                  >
                    {c.channel === "whatsapp" && <span className="shrink-0 self-center text-muted" title="Conversa do WhatsApp"><Icon name="whatsapp" className="h-3.5 w-3.5" /></span>}
                    <span className="min-w-0 flex-1 truncate">{c.title ?? "Sem título"}</span>
                    {!c.mine && <span className="max-w-24 shrink-0 truncate text-[11px] text-accent" title={`Conversa de ${c.ownerName ?? "outro usuário"}`}>{c.ownerName ?? "outro"}</span>}
                    {c.mine && c.visibility !== "PRIVADO" && <span className="shrink-0 text-[11px] text-faint">{VIS_LABEL[c.visibility].toLowerCase()}</span>}
                    {(pending[c.id] || live[c.id] || c.running) && <span className="shrink-0 animate-pulse text-[11px] text-accent" title="Resposta em andamento">respondendo…</span>}
                    {!c.running && !live[c.id] && c.unread && c.id !== conversation && <span className="shrink-0 rounded-full bg-accent px-1.5 text-[10px] font-medium text-accent-ink" title="Resposta nova não lida">nova</span>}
                    <span className="shrink-0 text-[11px] text-faint" title={c.archivedAt ? "Data do arquivamento" : undefined}>
                      {verArquivadas && c.archivedAt ? `arquivada ${when(c.archivedAt)}` : when(c.lastMessageAt)}
                    </span>
                  </button>
                  <button
                    onClick={() => arquivar(c, verArquivadas ? "restore" : "archive")}
                    className="rounded-md p-1.5 text-faint opacity-60 hover:bg-raised hover:text-accent group-hover:opacity-100"
                    aria-label={`${verArquivadas ? "Recuperar" : "Arquivar"} conversa ${c.title ?? ""}`}
                    title={verArquivadas ? "Recuperar" : "Arquivar"}
                  >
                    <Icon name={verArquivadas ? "refresh" : "archive"} className="h-3.5 w-3.5" />
                  </button>
                  <button
                    onClick={() => setExcluindo(c)}
                    className="rounded-md p-1.5 text-faint opacity-60 hover:bg-raised hover:text-danger group-hover:opacity-100"
                    aria-label={`${c.mine ? "Excluir" : "Sair da"} conversa ${c.title ?? ""}`}
                    title={c.mine ? "Excluir" : "Sair da conversa"}
                  >
                    <Icon name={c.mine ? "trash" : "close"} className="h-3.5 w-3.5" />
                  </button>
                  {excluindo?.id === c.id && (
                    <div className="w-full rounded-lg border border-danger px-3 py-2 text-xs" role="alertdialog" aria-label={c.mine ? "Confirmar exclusão" : "Confirmar saída"}>
                      {c.mine
                        ? <p>Excluir de vez a conversa &quot;{c.title ?? "Sem título"}&quot;? Mensagens e anexos são apagados para todos e <b>não tem como desfazer</b>.</p>
                        : <p>Sair da conversa &quot;{c.title ?? "Sem título"}&quot;? Ela some da sua lista; só quem é dono pode incluir você de novo.</p>}
                      <div className="mt-2 flex flex-wrap gap-2">
                        <Button size="sm" variant="danger" onClick={() => remove(c)}>{c.mine ? "Excluir de vez" : "Sair da conversa"}</Button>
                        {!verArquivadas && <Button size="sm" variant="outline" onClick={() => arquivar(c, "archive")}>Arquivar em vez disso</Button>}
                        <Button size="sm" variant="outline" onClick={() => setExcluindo(null)}>Cancelar</Button>
                      </div>
                    </div>
                  )}
                </li>
              ))}
            </ul>
            {recent && recent.length > recentLimit && (
              <button onClick={() => setRecentLimit((n) => n + 10)}
                className="mt-2 w-full rounded-lg border border-line px-2 py-1.5 text-xs text-muted hover:border-accent hover:text-accent">
                Ver mais 10
              </button>
            )}
          </div>
        )}

        <div ref={listRef} onScroll={onListScroll} onWheel={onListWheel} onKeyDown={onListKey} tabIndex={0}
          onTouchStart={segurarGesto} onTouchEnd={() => marcarGesto(800)} onTouchCancel={() => marcarGesto(800)}
          onPointerDown={(e) => { if (e.pointerType === "mouse" && e.target === e.currentTarget) segurarGesto(); }}
          onPointerUp={() => marcarGesto(150)}
          style={{ overflowAnchor: "auto" }}
          className="thin-scroll h-full space-y-3 overflow-y-auto px-3 py-4 outline-none">
          {!loading && messages.length === 0 && (
            <div className="mx-auto mt-8 max-w-xs text-center text-sm text-faint">
              Pergunte ou peça algo. O que está aberto nos painéis vai junto como contexto.
            </div>
          )}
          {messages.map((m) => {
            // Conversa compartilhada: a mensagem de outra pessoa fica à esquerda, com o nome; passar o mouse mostra autor e hora
            const mine = m.role !== "assistant" && (m.mine ?? true);
            const shared = conv ? conv.visibility !== "PRIVADO" || !conv.mine : false;
            const author = m.role === "assistant" ? "Geomis" : mine ? "Você" : m.authorName ?? "Usuário removido";
            const tip = `${author} · ${new Date(m.createdAt).toLocaleString("pt-BR", { day: "2-digit", month: "2-digit", hour: "2-digit", minute: "2-digit" })}`;
            const bubble =
              m.role === "comment"
                ? "whitespace-pre-wrap border border-dashed border-warn/60 bg-[color-mix(in_srgb,var(--color-warn)_12%,transparent)] text-ink italic"
                : m.role === "assistant"
                  ? m.content.startsWith("⚠️")
                    ? "rounded-bl-md border border-warn/60 bg-[color-mix(in_srgb,var(--color-warn)_12%,transparent)]" // aviso do provedor/sistema
                    : "rounded-bl-md border border-line bg-raised"
                  : mine
                    ? "whitespace-pre-wrap rounded-br-md bg-accent text-accent-ink"
                    : "whitespace-pre-wrap rounded-bl-md border border-accent/40 bg-accent-soft text-ink";
            return (
              <div key={m.id} className={mine ? "flex justify-end" : "flex"}>
                <div className="max-w-[88%]">
                  {(m.role === "comment" || (shared && m.role === "user" && !mine)) && (
                    <p className={`mb-0.5 text-[10px] text-faint ${mine ? "text-right" : ""}`}>
                      {m.role === "comment" ? `💬 comentário de ${author} · o agente não lê` : author}
                    </p>
                  )}
                  <MessageBubble m={m} mine={mine} tip={tip} bubble={bubble}
                    onReply={m.role === "comment" || m.id < 0 ? null : () => replyTo(m, author)} />
                </div>
              </div>
            );
          })}
          {conversation && live[conversation] ? <LiveReply view={live[conversation]} /> : sending && (
            <div className="flex">
              <div className="rounded-2xl rounded-bl-md border border-line bg-raised px-3 py-2 text-sm text-muted">
                <Typing />
              </div>
            </div>
          )}
        </div>
        {away && !showRecent && (
          <button type="button" onClick={goToLatest}
            className="absolute bottom-3 right-4 z-10 flex items-center gap-1 rounded-full border border-line bg-panel px-3 py-1.5 text-xs text-ink shadow-md hover:bg-raised"
            aria-label={novo ? "Ir para a nova resposta" : "Ir para as mensagens recentes"} title="Ir para o final da conversa">
            <Icon name="arrowDown" className="h-3.5 w-3.5" /> {novo ? "Nova resposta" : "Recentes"}
          </button>
        )}
      </div>

      {conv?.archivedAt && (
        <div className="flex flex-wrap items-center gap-2 border-t border-line p-3 text-xs text-muted">
          <span className="min-w-0 flex-1">Conversa arquivada em {new Date(conv.archivedAt).toLocaleDateString("pt-BR")}. Recupere para continuar.</span>
          <Button size="sm" onClick={() => arquivar(conv, "restore")}>Recuperar</Button>
          {error && <span className="w-full text-danger">{error}</span>}
        </div>
      )}
      <form onSubmit={send} className={`border-t border-line p-3 ${conv?.archivedAt ? "hidden" : ""}`}>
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
        {reply && (
          <div className="mb-2 flex items-start gap-2 rounded-lg border-l-2 border-accent bg-raised px-2 py-1.5 text-xs" aria-label="Mensagem marcada">
            <div className="min-w-0 flex-1">
              <p className="font-semibold text-accent">Respondendo a {reply.author}</p>
              <p className="line-clamp-2 whitespace-pre-wrap break-words text-muted">{reply.text}</p>
            </div>
            <button type="button" onClick={() => setReply(null)} className="shrink-0 text-muted hover:text-ink" aria-label="Tirar a mensagem marcada" title="Tirar a mensagem marcada">
              <Icon name="close" className="h-3.5 w-3.5" />
            </button>
          </div>
        )}
        {error && <p className="mb-2 text-xs text-danger">{error}</p>}
        {(attachments.length > 0 || uploading > 0) && (
          <div className="mb-2 flex flex-wrap gap-1.5" aria-label="Anexos">
            {attachments.map((a) => (
              <span key={a.id} title={a.preview} className="flex max-w-full items-center gap-1 rounded-lg border border-line bg-raised px-2 py-0.5 text-[11px]">
                <span className="truncate">📎 {a.name}</span>
                <span className="shrink-0 text-faint">{a.chars.toLocaleString("pt-BR")} car.</span>
                <button type="button" onClick={() => setAttachments((cur) => cur.filter((x) => x.id !== a.id))}
                  className="shrink-0 text-muted hover:text-ink" aria-label={`Tirar ${a.name}`}>×</button>
              </span>
            ))}
            {uploading > 0 && <span className="rounded-lg border border-dashed border-line px-2 py-0.5 text-[11px] text-faint">Lendo arquivo…</span>}
          </div>
        )}
        {zoomPic && (
          <div role="dialog" aria-modal="true" aria-label={`Imagem ${zoomPic.name}`} onClick={() => setZoomPic(null)}
            className="fixed inset-0 z-50 flex cursor-zoom-out items-center justify-center bg-black/80 p-4">
            {/* eslint-disable-next-line @next/next/no-img-element */}
            <img src={zoomPic.url} alt={zoomPic.name} className="max-h-full max-w-full rounded-lg object-contain" />
            <button type="button" autoFocus onClick={() => setZoomPic(null)} aria-label="Fechar imagem"
              className="absolute right-4 top-4 rounded-full bg-panel px-3 py-1 text-sm text-ink">✕</button>
          </div>
        )}
        {(pics.length > 0 || uploadingPics > 0) && (
          <div className="mb-2 flex flex-wrap items-center gap-1.5" aria-label="Imagens">
            {pics.map((p) => (
              <span key={p.id} className="relative">
                {/* eslint-disable-next-line @next/next/no-img-element */}
                <button type="button" onClick={() => setZoomPic(p)} aria-label={`Ampliar ${p.name}`} title="Clique para ampliar" className="block cursor-zoom-in">
                  <img src={p.url} alt={p.name} className="h-14 w-14 rounded-lg border border-line object-cover" />
                </button>
                <button type="button" onClick={() => dropPic(p)}
                  className="absolute -right-1.5 -top-1.5 flex h-4 w-4 items-center justify-center rounded-full border border-line bg-panel text-[10px] leading-none text-muted hover:text-ink"
                  aria-label={`Tirar ${p.name}`}>×</button>
              </span>
            ))}
            {uploadingPics > 0 && <span className="rounded-lg border border-dashed border-line px-2 py-0.5 text-[11px] text-faint">Enviando imagem…</span>}
            {current && !current.images && pics.length > 0 && (
              <span className="w-full text-[11px] text-faint">Este modelo não lê imagens: só o texto será enviado.</span>
            )}
          </div>
        )}
        {current && (
          <ModelPopover groups={models} alias={current.alias} label={current.label} effort={current.effort} efforts={current.efforts}
            note={current.note} disabled={!conversation || sending} onModel={changeModel} onEffort={changeEffort} />
        )}
        <div
          onDragOver={(e) => { if (e.dataTransfer.types.includes("Files")) e.preventDefault(); }}
          onDrop={(e) => {
            if (!e.dataTransfer.files.length) return;
            e.preventDefault();
            const all = Array.from(e.dataTransfer.files);
            const imgs = all.filter((f) => f.type.startsWith("image/"));
            if (imgs.length) attachPics(imgs);
            const rest = all.filter((f) => !f.type.startsWith("image/"));
            if (rest.length) attach(rest);
          }}
          className="flex items-end gap-2 rounded-xl border border-line bg-ground px-2 py-1.5 focus-within:border-accent"
        >
          <input ref={fileRef} type="file" multiple accept={ACCEPT} className="hidden" onChange={(e) => attach(e.target.files)} />
          <button type="button" onClick={() => fileRef.current?.click()} disabled={sending}
            className="rounded-lg p-1.5 text-muted hover:bg-raised hover:text-ink disabled:opacity-40"
            aria-label="Anexar arquivo (TXT ou PDF)" title="Anexar arquivo (TXT ou PDF, até 7 MB)">
            <Icon name="plus" />
          </button>
          <input ref={picRef} type="file" multiple accept="image/jpeg,image/png,image/gif,image/webp,image/*" className="hidden"
            onChange={(e) => attachPics(Array.from(e.target.files ?? []))} />
          <button type="button" onClick={() => picRef.current?.click()} disabled={sending}
            className="rounded-lg p-1.5 text-muted hover:bg-raised hover:text-ink disabled:opacity-40"
            aria-label="Anexar imagem" title="Anexar imagem (cole, arraste ou escolha; no celular, galeria ou câmera)">
            <Icon name="image" />
          </button>
          <textarea
            ref={inputRef}
            onPaste={onPaste}
            value={text}
            onChange={(e) => setText(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Enter" && !e.shiftKey && !e.nativeEvent.isComposing) send(e);
            }}
            rows={1}
            maxLength={8000}
            placeholder="Mensagem para o Geomis…"
            style={{ maxHeight: expanded ? "70vh" : "40vh" }}
            className={`thin-scroll flex-1 resize-none bg-transparent py-1 text-base outline-none md:text-sm ${expanded ? "min-h-48" : "min-h-6"}`}
          />
          <button type="button" onClick={() => setExpanded((v) => !v)}
            className="rounded-lg p-1.5 text-muted hover:bg-raised hover:text-ink"
            aria-label={expanded ? "Reduzir caixa de texto" : "Ampliar caixa de texto"} aria-pressed={expanded}
            title={expanded ? "Reduzir caixa de texto" : "Ampliar caixa de texto"}>
            <Icon name={expanded ? "shrink" : "expand"} />
          </button>
          {sending ? (
            <button type="button" onClick={stop} className="rounded-lg bg-danger p-1.5 text-white" aria-label="Parar a resposta" title="Parar a resposta">
              <Icon name="stop" />
            </button>
          ) : (
            <button type="submit" disabled={(!text.trim() && attachments.length === 0 && pics.length === 0) || uploading > 0 || uploadingPics > 0 || !conversation} className="rounded-lg bg-accent p-1.5 text-accent-ink disabled:opacity-40" aria-label="Enviar">
              <Icon name="send" />
            </button>
          )}
        </div>
        <p className="mt-1 text-[10px] text-faint">Enter envia · Shift+Enter quebra linha · + ou arraste para anexar TXT/PDF · cole ou arraste imagens · ações sensíveis pedem sua aprovação</p>
      </form>
    </div>
    </>
  );
}
