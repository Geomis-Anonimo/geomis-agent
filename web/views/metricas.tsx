"use client";

import Link from "next/link";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { api, fmt } from "@/lib/api";
import { useMe } from "@/lib/me";
import { useShareContext } from "@/lib/workspace";
import { Badge, Button, Card, Empty, Field, Modal, Notice, ViewHeader, inputCls, useAction } from "@/components/ui";

/** Módulo Métricas (REGRAS.md 22): fluxo ao vivo, consumo de IA e anomalias. Infraestrutura só para o admin (o backend também confere). */

// ---------- tipos (o que o backend devolve) ----------
type Estado = "saudavel" | "lento" | "erro" | "sem_dados";
type No = { id: string; rotulo: string; estado: Estado; temValor: boolean; metrica: { rotulo: string; unidade: string; valor: number } };
type Fluxo = { nos: No[]; anomaliasAbertas: number; aprendendo: boolean; geradoEm: string };
type Anomalia = {
  id: number; serie: string; no: string; rotulo: string; unidade: string; severidade: "info" | "atencao" | "erro";
  estado: "aberta" | "observando" | "resolvida"; valor: number; comparacao: string; causa: string | null; inicio: string;
  silenciadaAte: string | null; tarefaId: number | null; base: "faixa" | "limite";
};
type Serie = {
  id: string; rotulo: string; unidade: string; aprendendo: boolean; limiteFixo: number | null; ultimo: number | null;
  pontos: { ts: string; v: number }[]; banda: { ts: string; min: number; max: number }[];
};
type Detalhe = { id: string; rotulo: string; series: Serie[]; anomalias: Anomalia[] };
type PorProvedor = { provedor: string; estado: "ativo" | "ocioso" | "sem_chave"; chamadas: number; erros: number; tokensIn: number; tokensOut: number; custoUsd: number; custoEq: boolean; custoParcial: boolean };
type Consumo = {
  tokens: number; tokensIn: number; tokensOut: number; custoUsd: number; custoParcial: boolean; provedoresAtivos: number; chamadas: number; erros: number;
  provedores: PorProvedor[]; horas: { hora: string; tokensPorProvedor: Record<string, number> }[]; origens: { origem: string; chamadas: number; tokens: number }[];
};
type Preco = { modelo: string; entradaMi: number; saidaMi: number };
type Janela = { ativa?: boolean; inicio?: string; reset?: string; tokens?: number; limite?: number; pct?: number | string | null; aviso?: string };
type ClaudeCode = { semDados: boolean; motivo?: string; sessao?: Janela; semana?: Janela; opus?: Janela };

const PROV_NOME: Record<string, string> = { anthropic: "Anthropic (Claude)", openai: "OpenAI", gemini: "Google Gemini", deepseek: "DeepSeek", compat: "Compatível / OpenRouter" };
const ORIGEM_NOME: Record<string, string> = { chat: "Chat do painel", whatsapp: "WhatsApp", evolucoes: "Evoluções de código" };
const nomeProv = (p: string) => PROV_NOME[p] ?? p;
/** Cores por provedor (a legenda sempre traz o nome: a cor não é a única pista). */
const CORES = ["#3db4e2", "#e2a34b", "#4cc26a", "#b88be0", "#ee7468", "#8aa0b8"];

const ESTADO_COR: Record<Estado, string> = { saudavel: "var(--color-ok)", lento: "var(--color-warn)", erro: "var(--color-danger)", sem_dados: "var(--color-faint)" };
const ESTADO_TXT: Record<Estado, string> = { saudavel: "Saudável", lento: "Lento", erro: "Erro", sem_dados: "Sem dados" };
const SEV_TOM = { info: "neutral", atencao: "warn", erro: "danger" } as const;
const SEV_TXT = { info: "Informação", atencao: "Atenção", erro: "Erro" } as const;
const EST_TXT = { aberta: "Em aberto", observando: "Observando", resolvida: "Resolvida" } as const;

// ---------- formatação ----------
const nf = new Intl.NumberFormat("pt-BR", { maximumFractionDigits: 1 });
function tok(n: number): string {
  if (n >= 1_000_000) return `${nf.format(n / 1_000_000)} mi`;
  if (n >= 1_000) return `${nf.format(n / 1_000)} mil`;
  return String(n);
}
const usd = (n: number) => `US$ ${n.toLocaleString("pt-BR", { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
function valor(v: number | null | undefined, unidade: string): string {
  if (v === null || v === undefined || v < 0) return "—";
  return `${v >= 100 ? Math.round(v).toLocaleString("pt-BR") : nf.format(v)} ${unidade}`;
}
const hm = (iso?: string) => (iso ? new Date(iso).toLocaleTimeString("pt-BR", { timeZone: "America/Sao_Paulo", hour: "2-digit", minute: "2-digit" }) : "—");

function usePrefersReducedMotion(): boolean {
  const [r, setR] = useState(false);
  useEffect(() => {
    const m = window.matchMedia("(prefers-reduced-motion: reduce)");
    setR(m.matches);
    const on = () => setR(m.matches);
    m.addEventListener("change", on);
    return () => m.removeEventListener("change", on);
  }, []);
  return r;
}

/** Largura do contêiner (a Mesa divide a tela em painéis: o layout segue o painel, não a janela). */
function useWidth() {
  const ref = useRef<HTMLDivElement>(null);
  const [w, setW] = useState(900);
  useEffect(() => {
    if (!ref.current) return;
    const ro = new ResizeObserver((e) => setW(e[0].contentRect.width));
    ro.observe(ref.current);
    return () => ro.disconnect();
  }, []);
  return { ref, w };
}

// ---------- gráfico de linha com a faixa normal (SVG próprio) ----------
function Linha({ serie }: { serie: Serie }) {
  const W = 640, H = 170, PAD = 28;
  const pts = serie.pontos.map((p) => ({ t: new Date(p.ts).getTime(), v: p.v }));
  const banda = serie.banda.map((b) => ({ t: new Date(b.ts).getTime(), min: b.min, max: b.max }));
  if (pts.length < 2) return <p className="rounded-lg border border-dashed border-line px-3 py-6 text-center text-xs text-faint">Sem dados neste período.</p>;
  const t0 = pts[0].t, t1 = pts[pts.length - 1].t || t0 + 1;
  const ys = [...pts.map((p) => p.v), ...banda.flatMap((b) => [b.min, b.max]), ...(serie.limiteFixo !== null && !banda.length ? [serie.limiteFixo] : [])];
  const lo = Math.min(0, ...ys), hi = Math.max(...ys, 1);
  const x = (t: number) => PAD + ((t - t0) / Math.max(1, t1 - t0)) * (W - PAD - 8);
  const y = (v: number) => H - 22 - ((v - lo) / Math.max(1e-9, hi - lo)) * (H - 22 - 10);
  const linha = pts.map((p, i) => `${i ? "L" : "M"}${x(p.t).toFixed(1)},${y(p.v).toFixed(1)}`).join(" ");
  const area = banda.length > 1
    ? `${banda.map((b, i) => `${i ? "L" : "M"}${x(b.t).toFixed(1)},${y(b.max).toFixed(1)}`).join(" ")} ${[...banda].reverse().map((b) => `L${x(b.t).toFixed(1)},${y(b.min).toFixed(1)}`).join(" ")}Z`
    : "";
  const ultimo = pts[pts.length - 1];
  return (
    <svg viewBox={`0 0 ${W} ${H}`} className="w-full" role="img" aria-label={`${serie.rotulo}: ${pts.length} pontos${banda.length ? ", com a faixa normal" : ""}`}>
      <line x1={PAD} y1={H - 22} x2={W - 8} y2={H - 22} stroke="var(--color-line)" />
      <text x={PAD - 4} y={y(hi) + 4} textAnchor="end" fontSize="10" fill="var(--color-faint)">{nf.format(hi)}</text>
      <text x={PAD - 4} y={y(lo)} textAnchor="end" fontSize="10" fill="var(--color-faint)">{nf.format(lo)}</text>
      <text x={PAD} y={H - 6} fontSize="10" fill="var(--color-faint)">{hm(new Date(t0).toISOString())}</text>
      <text x={W - 8} y={H - 6} textAnchor="end" fontSize="10" fill="var(--color-faint)">{hm(new Date(t1).toISOString())}</text>
      {area && <path d={area} fill="var(--color-accent-soft)" opacity="0.9" />}
      {!banda.length && serie.limiteFixo !== null && (
        <line x1={PAD} x2={W - 8} y1={y(serie.limiteFixo)} y2={y(serie.limiteFixo)} stroke="var(--color-warn)" strokeDasharray="4 4" />
      )}
      <path d={linha} fill="none" stroke="var(--color-accent)" strokeWidth="2" strokeLinejoin="round" />
      <circle cx={x(ultimo.t)} cy={y(ultimo.v)} r="3.5" fill="var(--color-accent)" />
    </svg>
  );
}

// ---------- detalhe do nó ----------
function DetalheNo({ id, nome, admin, onClose, onChanged }: { id: string; nome: string; admin: boolean; onClose: () => void; onChanged: () => void }) {
  const [horas, setHoras] = useState(24);
  const [d, setD] = useState<Detalhe | null>(null);
  const { busy, msg, setMsg, run } = useAction();
  const load = useCallback(async () => setD(await api<Detalhe>(`metricas/no/${id}?horas=${horas}`)), [id, horas]);
  useEffect(() => { load().catch((e: Error) => setMsg({ kind: "err", text: e.message })); }, [load, setMsg]);
  return (
    <Modal title={`${nome}`} onClose={onClose} wide>
      <Notice msg={msg} onClose={() => setMsg(null)} />
      <div className="mb-3 flex flex-wrap gap-1.5" role="group" aria-label="Período">
        {[[1, "1 h"], [6, "6 h"], [24, "24 h"], [168, "7 dias"]].map(([h, l]) => (
          <Button key={h} size="sm" variant={horas === h ? "primary" : "outline"} onClick={() => setHoras(h as number)}>{l}</Button>
        ))}
      </div>
      {!d ? <p className="text-sm text-faint">Carregando…</p> : (
        <div className="space-y-4">
          {d.series.map((s) => (
            <div key={s.id} className="rounded-lg border border-line p-3">
              <div className="mb-1 flex flex-wrap items-baseline justify-between gap-2">
                <span className="text-sm font-medium">{s.rotulo}</span>
                <span className="font-mono text-sm">{valor(s.ultimo, s.unidade)}</span>
              </div>
              <Linha serie={s} />
              <p className="mt-1 text-[11px] text-faint">
                {s.aprendendo
                  ? `Faixa normal em aprendizado (menos de 7 dias de histórico): vale só o limite fixo${s.limiteFixo !== null ? ` de ${nf.format(s.limiteFixo)} ${s.unidade}` : " (esta série não tem limite fixo)"}.`
                  : "Área azul = faixa normal (média ± 3 desvios no mesmo dia da semana e hora)."}
              </p>
            </div>
          ))}
          <div>
            <h3 className="mb-2 text-sm font-semibold">Anomalias deste serviço</h3>
            {d.anomalias.length === 0 ? <Empty>Nenhuma anomalia registrada neste serviço.</Empty> : (
              <ListaAnomalias itens={d.anomalias} admin={admin} busy={busy} run={run} onChanged={async () => { await load(); onChanged(); }} />
            )}
          </div>
        </div>
      )}
    </Modal>
  );
}

// ---------- anomalias ----------
function ListaAnomalias({ itens, admin, busy, run, onChanged }: {
  itens: Anomalia[]; admin: boolean; busy: boolean; run: <T>(fn: () => Promise<T>, ok?: string) => Promise<T | undefined>; onChanged: () => void;
}) {
  return (
    <ul className="space-y-2">
      {itens.map((a) => (
        <li key={a.id} className="rounded-lg border border-line p-3">
          <div className="flex flex-wrap items-center gap-2">
            <Badge tone={SEV_TOM[a.severidade]}>{SEV_TXT[a.severidade]}</Badge>
            <Badge tone={a.estado === "aberta" ? "danger" : a.estado === "observando" ? "warn" : "ok"}>{EST_TXT[a.estado]}</Badge>
            <span className="text-sm font-medium">{a.rotulo}</span>
            <span className="ml-auto text-xs text-faint">desde {fmt(a.inicio)}</span>
          </div>
          <p className="mt-1.5 text-sm">
            <span className="font-mono">{valor(a.valor, a.unidade)}</span> · {a.comparacao}
            <span className="text-faint">{a.base === "limite" ? " (limite fixo: a faixa ainda está sendo aprendida)" : ""}</span>
          </p>
          {a.causa && <p className="mt-0.5 text-xs text-muted">Possível causa: {a.causa}.</p>}
          {a.silenciadaAte && new Date(a.silenciadaAte) > new Date() && <p className="mt-0.5 text-xs text-faint">Avisos silenciados até {hm(a.silenciadaAte)}.</p>}
          {admin && a.estado !== "resolvida" && (
            <div className="mt-2 flex flex-wrap gap-2">
              <Button size="sm" variant="outline" disabled={busy} onClick={() => run(async () => { await api(`metricas/anomalias/${a.id}/silenciar`, { method: "POST" }); onChanged(); }, "Avisos silenciados por 1 hora.")}>Silenciar 1 h</Button>
              {a.tarefaId ? (
                <Link href="/tarefas" className="inline-flex items-center rounded-lg border border-line px-2.5 py-1 text-xs text-accent hover:border-accent">Ver tarefa #{a.tarefaId}</Link>
              ) : (
                <Button size="sm" variant="outline" disabled={busy} onClick={() => run(async () => { await api(`metricas/anomalias/${a.id}/tarefa`, { method: "POST" }); onChanged(); }, "Tarefa criada no board de Tarefas.")}>Criar tarefa</Button>
              )}
            </div>
          )}
        </li>
      ))}
    </ul>
  );
}

function AbaAnomalias({ fluxo, onChanged }: { fluxo: Fluxo | null; onChanged: () => void }) {
  const [filtro, setFiltro] = useState<"ativas" | "resolvidas">("ativas");
  const [itens, setItens] = useState<Anomalia[] | null>(null);
  const { busy, msg, setMsg, run } = useAction();
  const load = useCallback(async () => setItens(await api<Anomalia[]>(`metricas/anomalias?filtro=${filtro}`)), [filtro]);
  useEffect(() => { load().catch((e: Error) => setMsg({ kind: "err", text: e.message })); }, [load, setMsg]);
  return (
    <div className="space-y-3">
      <Notice msg={msg} onClose={() => setMsg(null)} />
      {fluxo?.aprendendo && <Aprendendo />}
      <div className="flex gap-1.5" role="group" aria-label="Filtro">
        <Button size="sm" variant={filtro === "ativas" ? "primary" : "outline"} onClick={() => setFiltro("ativas")}>Ativas</Button>
        <Button size="sm" variant={filtro === "resolvidas" ? "primary" : "outline"} onClick={() => setFiltro("resolvidas")}>Resolvidas</Button>
      </div>
      {!itens ? <p className="text-sm text-faint">Carregando…</p> : itens.length === 0
        ? <Empty>{filtro === "ativas" ? "Nenhuma anomalia ativa. Tudo dentro do normal." : "Nenhuma anomalia resolvida ainda."}</Empty>
        : <ListaAnomalias itens={itens} admin busy={busy} run={run} onChanged={async () => { await load(); onChanged(); }} />}
    </div>
  );
}

function Aprendendo() {
  return (
    <p className="rounded-lg border border-line bg-accent-soft px-3 py-2 text-xs text-ink">
      Faixa normal em aprendizado: com menos de 7 dias de histórico, só os limites fixos geram anomalia. Depois disso, o sistema passa a comparar cada métrica com o que é normal para o mesmo dia da semana e hora.
    </p>
  );
}

// ---------- fluxo ao vivo ----------
type Pos = { x: number; y: number };
const POS: Record<string, Pos> = {
  cliente: { x: 80, y: 190 }, proxy: { x: 270, y: 190 }, api: { x: 480, y: 190 },
  ia: { x: 800, y: 60 }, whatsapp: { x: 800, y: 160 }, mcp: { x: 800, y: 260 }, banco: { x: 800, y: 360 },
};
const LIGACOES: [string, string][] = [["cliente", "proxy"], ["proxy", "api"], ["api", "ia"], ["api", "whatsapp"], ["api", "mcp"], ["api", "banco"]];
const NW = 150, NH = 64;

/** Trilha em ângulos retos com cantos arredondados, como num circuito. */
function trilha(a: Pos, b: Pos): string {
  const x1 = a.x + NW / 2, x2 = b.x - NW / 2;
  if (Math.abs(a.y - b.y) < 1) return `M${x1},${a.y} L${x2},${b.y}`;
  const mx = (x1 + x2) / 2, r = 10, dir = b.y > a.y ? 1 : -1;
  return `M${x1},${a.y} L${mx - r},${a.y} Q${mx},${a.y} ${mx},${a.y + dir * r} L${mx},${b.y - dir * r} Q${mx},${b.y} ${mx + r},${b.y} L${x2},${b.y}`;
}

function FluxoSvg({ nos, onOpen, reduzido }: { nos: Record<string, No>; onOpen: (id: string) => void; reduzido: boolean }) {
  return (
    <svg viewBox="0 0 900 430" className="w-full" role="group" aria-label="Fluxo de uma requisição: cliente, proxy, servidor e serviços">
      {LIGACOES.map(([a, b], i) => {
        const alvo = nos[b];
        const cor = ESTADO_COR[alvo?.estado ?? "sem_dados"];
        const d = trilha(POS[a], POS[b]);
        return (
          <g key={`${a}-${b}`}>
            <path d={d} fill="none" stroke="var(--color-line)" strokeWidth="3" />
            <path id={`trilha-${i}`} d={d} fill="none" stroke={cor} strokeWidth="2" className="metricas-trilha" opacity="0.9" />
            {!reduzido && alvo?.estado !== "sem_dados" && (
              <circle r="3.5" fill={cor}>
                <animateMotion dur={`${2.2 + (i % 3) * 0.5}s`} repeatCount="indefinite" begin={`${i * 0.3}s`}>
                  <mpath href={`#trilha-${i}`} />
                </animateMotion>
              </circle>
            )}
          </g>
        );
      })}
      {Object.values(nos).filter((n) => POS[n.id]).map((n) => {
        const p = POS[n.id];
        const cor = ESTADO_COR[n.estado];
        return (
          <g key={n.id} role="button" tabIndex={0} aria-label={`${n.rotulo}: ${ESTADO_TXT[n.estado]}. Abrir detalhe`} style={{ cursor: "pointer" }}
            onClick={() => onOpen(n.id)} onKeyDown={(e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); onOpen(n.id); } }}>
            <rect x={p.x - NW / 2} y={p.y - NH / 2} width={NW} height={NH} rx="12" fill="var(--color-panel)" stroke={cor} strokeWidth="2" />
            <circle cx={p.x - NW / 2 + 14} cy={p.y - NH / 2 + 15} r="4" fill={cor} />
            <text x={p.x - NW / 2 + 24} y={p.y - NH / 2 + 19} fontSize="12" fontWeight="600" fill="var(--color-ink)">{n.rotulo}</text>
            <text x={p.x - NW / 2 + 14} y={p.y + 10} fontSize="15" fontFamily="var(--font-mono)" fill="var(--color-ink)">{n.temValor ? valor(n.metrica.valor, n.metrica.unidade) : "—"}</text>
            <text x={p.x - NW / 2 + 14} y={p.y + 25} fontSize="10" fill="var(--color-faint)">{ESTADO_TXT[n.estado]}</text>
          </g>
        );
      })}
    </svg>
  );
}

/** Celular: o mesmo fluxo na vertical. */
function FluxoVertical({ nos, onOpen }: { nos: Record<string, No>; onOpen: (id: string) => void }) {
  const ordem = ["cliente", "proxy", "api", "ia", "whatsapp", "mcp", "banco"];
  return (
    <ol className="mx-auto max-w-sm">
      {ordem.filter((id) => nos[id]).map((id, i, arr) => {
        const n = nos[id];
        return (
          <li key={id} className="flex flex-col items-center">
            <button onClick={() => onOpen(id)} className="w-full rounded-xl border-2 bg-panel px-3 py-2 text-left" style={{ borderColor: ESTADO_COR[n.estado] }} aria-label={`${n.rotulo}: ${ESTADO_TXT[n.estado]}. Abrir detalhe`}>
              <span className="flex items-center gap-2 text-sm font-semibold"><span className="inline-block h-2 w-2 rounded-full" style={{ background: ESTADO_COR[n.estado] }} />{n.rotulo}</span>
              <span className="mt-0.5 block font-mono text-base">{n.temValor ? valor(n.metrica.valor, n.metrica.unidade) : "—"}</span>
              <span className="text-[11px] text-faint">{ESTADO_TXT[n.estado]}</span>
            </button>
            {i < arr.length - 1 && <span aria-hidden className="metricas-trilha-v my-0.5 h-5 border-l-2 border-dashed" style={{ borderColor: ESTADO_COR[nos[arr[i + 1]].estado] }} />}
          </li>
        );
      })}
    </ol>
  );
}

function AbaFluxo({ fluxo, erro, onChanged }: { fluxo: Fluxo | null; erro: string | null; onChanged: () => void }) {
  const { ref, w } = useWidth();
  const reduzido = usePrefersReducedMotion();
  const [aberto, setAberto] = useState<string | null>(null);
  const nos = useMemo(() => Object.fromEntries((fluxo?.nos ?? []).map((n) => [n.id, n])), [fluxo]);
  const nome = aberto ? nos[aberto]?.rotulo ?? aberto : "";
  const extras = ["lembretes", "evolucoes"].filter((id) => nos[id]);
  return (
    <div className="space-y-3" ref={ref}>
      {erro && <p className="text-sm text-danger">{erro}</p>}
      {fluxo?.aprendendo && <Aprendendo />}
      {!fluxo ? <p className="text-sm text-faint">Carregando…</p> : (
        <Card title="Fluxo de uma requisição" actions={<span className="text-[11px] text-faint">Atualiza a cada 5 s{reduzido ? " · animação desligada" : ""}</span>}>
          {w < 640 ? <FluxoVertical nos={nos} onOpen={setAberto} /> : <FluxoSvg nos={nos} onOpen={setAberto} reduzido={reduzido} />}
          <p className="mt-2 text-[11px] text-faint">O Proxy/TLS é medido pelas requisições que chegam com os cabeçalhos do proxy (X-Forwarded-*): o sistema não enxerga o proxy por dentro.</p>
        </Card>
      )}
      {extras.length > 0 && (
        <div className="grid gap-2 sm:grid-cols-2">
          {extras.map((id) => (
            <button key={id} onClick={() => setAberto(id)} className="rounded-xl border-2 bg-panel px-3 py-2 text-left" style={{ borderColor: ESTADO_COR[nos[id].estado] }}>
              <span className="text-sm font-semibold">{nos[id].rotulo}</span>
              <span className="block font-mono text-base">{nos[id].temValor ? valor(nos[id].metrica.valor, nos[id].metrica.unidade) : "—"}</span>
              <span className="text-[11px] text-faint">{nos[id].metrica.rotulo} · {ESTADO_TXT[nos[id].estado]}</span>
            </button>
          ))}
        </div>
      )}
      {aberto && <DetalheNo id={aberto} nome={nome} admin onClose={() => setAberto(null)} onChanged={onChanged} />}
    </div>
  );
}

// ---------- consumo de IA ----------
function Kpi({ rotulo, valor: v, nota }: { rotulo: string; valor: string; nota?: string }) {
  return (
    <div className="rounded-xl border border-line bg-panel p-3">
      <p className="text-[11px] uppercase tracking-wide text-faint">{rotulo}</p>
      <p className="mt-1 font-display text-2xl font-semibold">{v}</p>
      {nota && <p className="text-[11px] text-faint">{nota}</p>}
    </div>
  );
}

function Empilhado({ horas, provedores }: { horas: Consumo["horas"]; provedores: string[] }) {
  if (horas.length === 0) return <Empty>Sem dados neste período.</Empty>;
  const W = 640, H = 180, PAD = 34;
  const totais = horas.map((h) => Object.values(h.tokensPorProvedor).reduce((a, b) => a + b, 0));
  const max = Math.max(1, ...totais);
  const bw = Math.max(2, Math.min(24, (W - PAD - 8) / horas.length - 2));
  const passo = (W - PAD - 8) / horas.length;
  return (
    <svg viewBox={`0 0 ${W} ${H}`} className="w-full" role="img" aria-label={`Tokens por hora, empilhados por provedor: ${horas.length} horas`}>
      <line x1={PAD} y1={H - 22} x2={W - 8} y2={H - 22} stroke="var(--color-line)" />
      <text x={PAD - 4} y={14} textAnchor="end" fontSize="10" fill="var(--color-faint)">{tok(max)}</text>
      {horas.map((h, i) => {
        let base = H - 22;
        const x = PAD + i * passo;
        return (
          <g key={h.hora}>
            <title>{`${fmt(h.hora)}: ${tok(totais[i])} tokens`}</title>
            {provedores.map((p, k) => {
              const v = h.tokensPorProvedor[p] ?? 0;
              if (!v) return null;
              const alt = (v / max) * (H - 22 - 16);
              base -= alt;
              return <rect key={p} x={x} y={base} width={bw} height={alt} fill={CORES[k % CORES.length]} rx="1" />;
            })}
          </g>
        );
      })}
      <text x={PAD} y={H - 6} fontSize="10" fill="var(--color-faint)">{fmt(horas[0].hora)}</text>
      <text x={W - 8} y={H - 6} textAnchor="end" fontSize="10" fill="var(--color-faint)">{fmt(horas[horas.length - 1].hora)}</text>
    </svg>
  );
}

function CartaoClaudeCode() {
  const [c, setC] = useState<ClaudeCode | null>(null);
  const [erro, setErro] = useState<string | null>(null);
  useEffect(() => { api<ClaudeCode>("metricas/claude-code").then(setC).catch((e: Error) => setErro(e.message)); }, []);
  const barra = (j: Janela | undefined, rotulo: string, extra?: string) => {
    const pct = typeof j?.pct === "number" ? Math.min(100, j.pct) : null;
    return (
      <div className="min-w-0">
        <div className="flex items-baseline justify-between gap-2 text-xs"><span className="font-medium">{rotulo}</span><span className="font-mono">{pct === null ? "— (defina o limite em Ajustes)" : `${Math.round(pct)}%`}</span></div>
        <div className="mt-1 h-2 overflow-hidden rounded-full bg-raised" role="progressbar" aria-valuenow={pct ?? undefined} aria-valuemin={0} aria-valuemax={100} aria-label={rotulo}>
          <div className="h-full rounded-full" style={{ width: `${pct ?? 0}%`, background: pct !== null && pct >= 90 ? "var(--color-danger)" : pct !== null && pct >= 70 ? "var(--color-warn)" : "var(--color-accent)" }} />
        </div>
        <p className="mt-1 text-[11px] text-faint">{tok(j?.tokens ?? 0)} tokens{extra ? ` · ${extra}` : ""}</p>
      </div>
    );
  };
  return (
    <Card title="Claude Code (assinatura)" actions={<Badge tone="warn">estimativa</Badge>}>
      {erro ? <p className="text-sm text-danger">{erro}</p> : !c ? <p className="text-sm text-faint">Carregando…</p> : c.semDados ? (
        <Empty>Sem dados do Claude Code. {c.motivo}</Empty>
      ) : (
        <div className="space-y-3">
          <div className="grid gap-4 sm:grid-cols-3">
            {barra(c.sessao, "Sessão de 5 h", c.sessao?.reset ? `${c.sessao.ativa ? "reset" : "encerrou"} às ${hm(c.sessao.reset)}` : undefined)}
            {barra(c.semana, "Semana", c.semana?.reset ? `reset ${fmt(c.semana.reset)}` : undefined)}
            {barra(c.opus, "Opus (semana)")}
          </div>
          {c.sessao?.aviso && <p className="rounded-lg border border-line bg-raised px-3 py-2 text-xs text-warn">⚠ {c.sessao.aviso}</p>}
          <p className="text-[11px] text-faint">Estimativa: o servidor soma os tokens dos registros locais do Claude Code. A Anthropic não tem API oficial para a cota; os limites e o reset semanal são os que você informou em Ajustes. O reset da sessão vem da primeira mensagem da janela de 5 h.</p>
        </div>
      )}
    </Card>
  );
}

function AbaConsumo({ admin }: { admin: boolean }) {
  const [periodo, setPeriodo] = useState<"hoje" | "7d" | "30d">("hoje");
  const [provedor, setProvedor] = useState("");
  const [c, setC] = useState<Consumo | null>(null);
  const { msg, setMsg } = useAction();
  useEffect(() => {
    api<Consumo>(`metricas/ia?periodo=${periodo}${provedor ? `&provedor=${provedor}` : ""}`).then(setC).catch((e: Error) => setMsg({ kind: "err", text: e.message }));
  }, [periodo, provedor, setMsg]);
  const nomes = c?.provedores.map((p) => p.provedor) ?? [];
  useShareContext("Métricas: consumo de IA", c ? `Período ${periodo}: ${tok(c.tokens)} tokens, ${c.chamadas} chamadas, ${c.erros} com erro.` : "");
  return (
    <div className="space-y-3">
      <Notice msg={msg} onClose={() => setMsg(null)} />
      <div className="flex flex-wrap items-center gap-2">
        <div className="flex gap-1.5" role="group" aria-label="Período">
          {([["hoje", "Hoje"], ["7d", "7 dias"], ["30d", "30 dias"]] as const).map(([v, l]) => (
            <Button key={v} size="sm" variant={periodo === v ? "primary" : "outline"} onClick={() => setPeriodo(v)}>{l}</Button>
          ))}
        </div>
        <select aria-label="Provedor" className={`${inputCls} !w-auto`} value={provedor} onChange={(e) => setProvedor(e.target.value)}>
          <option value="">Todos os provedores</option>
          {nomes.map((p) => <option key={p} value={p}>{nomeProv(p)}</option>)}
        </select>
      </div>
      {!c ? <p className="text-sm text-faint">Carregando…</p> : (
        <>
          <div className="grid grid-cols-2 gap-2 lg:grid-cols-4">
            <Kpi rotulo="Tokens" valor={tok(c.tokens)} nota={`${tok(c.tokensIn)} entrada · ${tok(c.tokensOut)} saída`} />
            <Kpi rotulo="Custo estimado" valor={c.custoUsd > 0 || !c.custoParcial ? usd(c.custoUsd) : "—"} nota={c.custoParcial ? "há modelos sem preço (veja Ajustes)" : "calculado com a tabela de preços"} />
            <Kpi rotulo="Provedores ativos" valor={String(c.provedoresAtivos)} nota={`de ${c.provedores.length} cadastrados`} />
            <Kpi rotulo="Chamadas com erro" valor={String(c.erros)} nota={`de ${c.chamadas} chamadas`} />
          </div>
          <Card title="Por provedor">
            <div className="overflow-x-auto">
              <table className="w-full min-w-[560px] text-left text-sm">
                <thead className="text-[11px] uppercase text-faint"><tr><th className="py-1 pr-2">Provedor</th><th className="pr-2">Estado</th><th className="pr-2 text-right">Tokens</th><th className="pr-2 text-right">Custo</th><th className="pr-2 text-right">Erros</th><th className="text-right">Limite / saldo</th></tr></thead>
                <tbody>
                  {c.provedores.map((p) => (
                    <tr key={p.provedor} className={`border-t border-line ${p.estado === "sem_chave" ? "opacity-50" : ""}`}>
                      <td className="py-1.5 pr-2 font-medium">{nomeProv(p.provedor)}</td>
                      <td className="pr-2">
                        {p.estado === "sem_chave" ? (<span className="flex items-center gap-2"><Badge>Sem chave</Badge><Link className="text-xs text-accent underline" href="/configuracoes">Cadastrar chave</Link></span>)
                          : <Badge tone={p.estado === "ativo" ? "ok" : "neutral"}>{p.estado === "ativo" ? "Ativo" : "Sem uso no período"}</Badge>}
                      </td>
                      <td className="pr-2 text-right font-mono">{tok(p.tokensIn + p.tokensOut)}</td>
                      <td className="pr-2 text-right font-mono">{p.tokensIn + p.tokensOut === 0 ? "—" : p.custoParcial && p.custoUsd === 0 ? "—" : `${usd(p.custoUsd)}${p.custoEq ? " eq." : ""}`}</td>
                      <td className="pr-2 text-right font-mono">{p.erros}</td>
                      <td className="text-right font-mono text-faint" title="Só aparece quando o provedor expõe o dado. Nunca é estimado.">—</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            <p className="mt-2 text-[11px] text-faint">&quot;eq.&quot; = custo equivalente de uma assinatura (o que custaria na API). Saldo, cota e limite só aparecem quando o provedor expõe o dado; hoje nenhum provedor é consultado, por isso &quot;—&quot;.</p>
          </Card>
          <Card title="Tokens por hora" actions={
            <div className="flex flex-wrap gap-2 text-[11px]">{nomes.filter((n) => c.horas.some((h) => h.tokensPorProvedor[n])).map((n) => (
              <span key={n} className="flex items-center gap-1"><span className="inline-block h-2.5 w-2.5 rounded-sm" style={{ background: CORES[nomes.indexOf(n) % CORES.length] }} />{nomeProv(n)}</span>
            ))}</div>}>
            <Empilhado horas={c.horas} provedores={nomes} />
          </Card>
          <Card title="Consumo por origem">
            {c.origens.length === 0 ? <Empty>Sem dados neste período.</Empty> : (
              <ul className="space-y-2">
                {c.origens.map((o) => (
                  <li key={o.origem}>
                    <div className="flex justify-between text-xs"><span>{ORIGEM_NOME[o.origem] ?? o.origem}</span><span className="font-mono">{tok(o.tokens)} · {o.chamadas} chamadas</span></div>
                    <div className="mt-1 h-2 rounded-full bg-raised"><div className="h-full rounded-full bg-accent" style={{ width: `${(o.tokens / Math.max(1, c.origens[0].tokens)) * 100}%` }} /></div>
                  </li>
                ))}
              </ul>
            )}
          </Card>
        </>
      )}
      {admin && <CartaoClaudeCode />}
    </div>
  );
}

// ---------- ajustes (admin) ----------
const PARAMS: { k: string; l: string; d: string }[] = [
  { k: "sigmas", l: "Desvios para anomalia", d: "Fora de média ± N desvios (padrão 3)" },
  { k: "minutos", l: "Minutos seguidos fora", d: "Tempo mínimo antes de abrir a anomalia (padrão 3)" },
  { k: "dias_minimos", l: "Dias de histórico", d: "Antes disso, só limites fixos (padrão 7)" },
  { k: "semanas", l: "Semanas na faixa normal", d: "Janela usada para média e desvio (padrão 4)" },
  { k: "intervalo_aviso_min", l: "Intervalo entre avisos (min)", d: "Para não repetir o aviso da mesma anomalia (padrão 30)" },
  { k: "ret_bruto_dias", l: "Retenção: bruto (dias)", d: "Padrão 7" },
  { k: "ret_min_dias", l: "Retenção: por minuto (dias)", d: "Padrão 30" },
  { k: "ret_hora_dias", l: "Retenção: por hora (dias)", d: "Padrão 365" },
  { k: "claude_limite_sessao", l: "Claude Code: limite da sessão (tokens)", d: "0 = não informado" },
  { k: "claude_limite_semana", l: "Claude Code: limite da semana (tokens)", d: "0 = não informado" },
  { k: "claude_limite_opus", l: "Claude Code: limite do Opus (tokens)", d: "0 = não informado" },
  { k: "claude_reset_dia", l: "Claude Code: dia do reset semanal", d: "1 = segunda … 7 = domingo" },
  { k: "claude_reset_hora", l: "Claude Code: hora do reset semanal", d: "0 a 23, horário de São Paulo" },
];

function AbaAjustes() {
  const [precos, setPrecos] = useState<Preco[] | null>(null);
  const [cfg, setCfg] = useState<Record<string, string> | null>(null);
  const [novo, setNovo] = useState({ modelo: "", entrada: "", saida: "" });
  const { busy, msg, setMsg, run } = useAction();
  useEffect(() => {
    Promise.all([api<Preco[]>("metricas/ia/precos"), api<Record<string, string>>("metricas/config")])
      .then(([p, c]) => { setPrecos(p); setCfg(c); }).catch((e: Error) => setMsg({ kind: "err", text: e.message }));
  }, [setMsg]);
  const num = (s: string) => Number(s.replace(",", "."));
  return (
    <div className="space-y-3">
      <Notice msg={msg} onClose={() => setMsg(null)} />
      <Card title="Preço por modelo (US$ por milhão de tokens)">
        <p className="mb-2 text-xs text-muted">O custo estimado = tokens ÷ 1.000.000 × preço. O id do modelo vale como prefixo (gpt-4o cobre gpt-4o-2024-08-06). Se o provedor devolve o custo real, ele vale no lugar. Sem preço cadastrado, o custo aparece como &quot;—&quot;.</p>
        {precos && precos.length === 0 && <Empty>Nenhum preço cadastrado ainda.</Empty>}
        {precos && precos.length > 0 && (
          <table className="mb-3 w-full text-left text-sm">
            <thead className="text-[11px] uppercase text-faint"><tr><th>Modelo</th><th className="text-right">Entrada</th><th className="text-right">Saída</th><th /></tr></thead>
            <tbody>{precos.map((p) => (
              <tr key={p.modelo} className="border-t border-line">
                <td className="py-1 font-mono text-xs">{p.modelo}</td><td className="text-right font-mono">{p.entradaMi}</td><td className="text-right font-mono">{p.saidaMi}</td>
                <td className="text-right"><Button size="sm" variant="danger" disabled={busy} onClick={() => run(async () => setPrecos(await api<Preco[]>("metricas/ia/precos/remover", { method: "POST", body: JSON.stringify({ modelo: p.modelo }) })))}>Remover</Button></td>
              </tr>))}</tbody>
          </table>
        )}
        <div className="grid gap-2 sm:grid-cols-4">
          <Field label="Modelo"><input className={inputCls} value={novo.modelo} onChange={(e) => setNovo({ ...novo, modelo: e.target.value })} placeholder="gpt-4o" /></Field>
          <Field label="Entrada"><input className={inputCls} inputMode="decimal" value={novo.entrada} onChange={(e) => setNovo({ ...novo, entrada: e.target.value })} /></Field>
          <Field label="Saída"><input className={inputCls} inputMode="decimal" value={novo.saida} onChange={(e) => setNovo({ ...novo, saida: e.target.value })} /></Field>
          <div className="flex items-end"><Button disabled={busy || !novo.modelo || !novo.entrada || !novo.saida} onClick={() => run(async () => {
            setPrecos(await api<Preco[]>("metricas/ia/precos", { method: "PUT", body: JSON.stringify({ modelo: novo.modelo, entradaMi: num(novo.entrada), saidaMi: num(novo.saida) }) }));
            setNovo({ modelo: "", entrada: "", saida: "" });
          }, "Preço salvo.")}>Salvar preço</Button></div>
        </div>
      </Card>
      <Card title="Parâmetros">
        {!cfg ? <p className="text-sm text-faint">Carregando…</p> : (
          <>
            <div className="grid gap-3 sm:grid-cols-2">
              {PARAMS.map((p) => (
                <Field key={p.k} label={p.l} hint={p.d}>
                  <input className={inputCls} inputMode="decimal" value={cfg[p.k] ?? ""} onChange={(e) => setCfg({ ...cfg, [p.k]: e.target.value })} />
                </Field>
              ))}
            </div>
            <div className="mt-3"><Button disabled={busy} onClick={() => run(async () => {
              const { claude_zona: _zona, ...nums } = cfg;
              setCfg(await api<Record<string, string>>("metricas/config", { method: "PUT", body: JSON.stringify(nums) }));
            }, "Parâmetros salvos.")}>Salvar parâmetros</Button></div>
          </>
        )}
      </Card>
    </div>
  );
}

// ---------- tela ----------
type Aba = "fluxo" | "consumo" | "anomalias" | "ajustes";

export function MetricasView() {
  const me = useMe();
  const admin = me?.admin ?? false;
  const [aba, setAba] = useState<Aba>("consumo");
  const [fluxo, setFluxo] = useState<Fluxo | null>(null);
  const [erro, setErro] = useState<string | null>(null);
  const escolhida = useRef(false);

  const carregarFluxo = useCallback(async () => {
    try {
      setFluxo(await api<Fluxo>("metricas/fluxo"));
      setErro(null);
    } catch (e) {
      setErro((e as Error).message);
    }
  }, []);

  // O admin abre no fluxo; os demais, no consumo de IA
  useEffect(() => { if (admin && !escolhida.current) setAba("fluxo"); }, [admin]);
  // Atualiza a cada 5 s só enquanto a aba aberta usa o fluxo e a janela está visível
  useEffect(() => {
    if (!admin) return;
    carregarFluxo();
    const t = setInterval(() => { if (!document.hidden) carregarFluxo(); }, 5000);
    return () => clearInterval(t);
  }, [admin, carregarFluxo]);

  const abas: [Aba, string][] = admin
    ? [["fluxo", "Fluxo ao vivo"], ["consumo", "Consumo de IA"], ["anomalias", "Anomalias"], ["ajustes", "Ajustes"]]
    : [["consumo", "Consumo de IA"]];
  useShareContext("Métricas", fluxo ? `Anomalias abertas: ${fluxo.anomaliasAbertas}. ${fluxo.nos.map((n) => `${n.rotulo}: ${ESTADO_TXT[n.estado]}`).join("; ")}` : "");

  return (
    <div>
      <ViewHeader title="Métricas" subtitle={admin ? "Fluxo do sistema, consumo de IA e anomalias" : "Seu consumo de IA"} />
      {admin && fluxo && fluxo.anomaliasAbertas > 0 && (
        <button onClick={() => { escolhida.current = true; setAba("anomalias"); }} className="mb-3 flex w-full items-center gap-2 rounded-lg border border-danger bg-panel px-3 py-2 text-left text-sm text-danger">
          <span aria-hidden>⚠</span> {fluxo.anomaliasAbertas} {fluxo.anomaliasAbertas === 1 ? "anomalia em aberto" : "anomalias em aberto"}. Toque para ver.
        </button>
      )}
      {abas.length > 1 && (
        <div className="mb-4 flex gap-1.5 overflow-x-auto" role="tablist" aria-label="Seções das métricas">
          {abas.map(([id, l]) => (
            <Button key={id} role="tab" aria-selected={aba === id} size="sm" variant={aba === id ? "primary" : "outline"} onClick={() => { escolhida.current = true; setAba(id); }}>{l}</Button>
          ))}
        </div>
      )}
      {aba === "fluxo" && admin && <AbaFluxo fluxo={fluxo} erro={erro} onChanged={carregarFluxo} />}
      {aba === "consumo" && <AbaConsumo admin={admin} />}
      {aba === "anomalias" && admin && <AbaAnomalias fluxo={fluxo} onChanged={carregarFluxo} />}
      {aba === "ajustes" && admin && <AbaAjustes />}
    </div>
  );
}
