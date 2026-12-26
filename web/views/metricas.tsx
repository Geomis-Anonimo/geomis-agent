"use client";

import Link from "next/link";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { api, fmt } from "@/lib/api";
import { useMe } from "@/lib/me";
import { useShareContext } from "@/lib/workspace";
import { Badge, Button, Card, Empty, Field, Notice, inputCls, useAction } from "@/components/ui";
import { Icon } from "@/components/icons";
import { CartaoLimpeza } from "./limpeza";

/** Módulo Métricas (REGRAS.md 22): fluxo ao vivo, consumo de IA e anomalias. Infraestrutura só para o admin (o backend também confere). */

// ---------- tipos (o que o backend devolve) ----------
type Estado = "saudavel" | "lento" | "erro" | "sem_dados";
type No = { id: string; rotulo: string; estado: Estado; temValor: boolean; metrica: { rotulo: string; unidade: string; valor: number } };
type Fluxo = { nos: No[]; anomaliasAbertas: number; criticas: number; avisos: number; aprendendo: boolean; geradoEm: string };
type Anomalia = {
  id: number; serie: string; no: string; rotulo: string; unidade: string; severidade: Gravidade;
  estado: "aberta" | "observando" | "resolvida"; valor: number; comparacao: string; causa: string | null; inicio: string;
  silenciadaAte: string | null; tarefaId: number | null; base: "faixa" | "limite" | "estado"; raizId: number | null;
  esperado: number | null; gravidadeIncidente: Gravidade;
  detalhe: {
    atual: number | null; faixaMin: number | null; faixaMax: number | null; acima: boolean; datas: number | null;
    baseFraca: boolean; feriado: boolean; parada: boolean; fim: string | null; duracaoS: number;
  };
};
type Gravidade = "aviso" | "critico";
type Valor = { tokens: number; custoUsd: number };
type LinhaMedia = { nome: string; hoje: Valor; media7: Valor; media30: Valor; vezes7: number | null };
type Media = {
  dias7: number; dias30: number; total: LinhaMedia; mes: Valor; projecaoMes: Valor | null; custoParcial: boolean;
  provedores: LinhaMedia[]; modelos: LinhaMedia[]; origens: LinhaMedia[];
  dias: Dia[]; opcoesModelo: string[]; opcoesOrigem: string[];
};
type Dia = { data: string; tokens: number; custoUsd: number; media7: Valor | null };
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
const PROV_ICONE: Record<string, string> = { anthropic: "terminal", openai: "brain", gemini: "sites", deepseek: "brain", compat: "route" };
const ORIGEM_NOME: Record<string, string> = { chat: "Chat do painel", whatsapp: "WhatsApp", evolucoes: "Evoluções de código" };
const nomeProv = (p: string) => PROV_NOME[p] ?? p;
/** Tons do empilhado: só as variáveis de tema (a legenda sempre traz o nome: a cor não é a única pista). */
const TONS = [
  "var(--color-accent)", "var(--color-muted)", "var(--color-faint)",
  "color-mix(in srgb, var(--color-accent) 50%, var(--color-ink))", "color-mix(in srgb, var(--color-accent) 45%, var(--color-panel))", "color-mix(in srgb, var(--color-muted) 50%, var(--color-panel))",
];

/** Saudável = acento, lento = âmbar (aviso), erro = vermelho (perigo). */
const ESTADO_COR: Record<Estado, string> = { saudavel: "var(--color-accent)", lento: "var(--color-warn)", erro: "var(--color-danger)", sem_dados: "var(--color-faint)" };
const ESTADO_TXT: Record<Estado, string> = { saudavel: "Saudável", lento: "Lento", erro: "Erro", sem_dados: "Sem dados" };
const estadoSuave = (e: Estado) => (e === "saudavel" ? "var(--color-accent-soft)" : e === "sem_dados" ? "var(--color-raised)" : `color-mix(in srgb, ${ESTADO_COR[e]} 14%, var(--color-panel))`);
const NO_ICONE: Record<string, string> = { cliente: "user", proxy: "shield", api: "server", ia: "robot", whatsapp: "whatsapp", mcp: "mcps", banco: "database", lembretes: "lembretes", evolucoes: "git" };
const SEV_COR = { aviso: "var(--color-warn)", critico: "var(--color-danger)" } as const;
const SEV_TOM = { aviso: "warn", critico: "danger" } as const;
const SEV_TXT = { aviso: "Aviso", critico: "Crítico" } as const;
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
const ms = (v: number | null | undefined) => (v === null || v === undefined || v < 0 ? "—" : v >= 1000 ? `${nf.format(v / 1000)} s` : `${Math.round(v)} ms`);
const hm = (iso?: string) => (iso ? new Date(iso).toLocaleTimeString("pt-BR", { timeZone: "America/Sao_Paulo", hour: "2-digit", minute: "2-digit" }) : "—");
function emFaltam(iso?: string): string {
  if (!iso) return "";
  const min = Math.round((new Date(iso).getTime() - Date.now()) / 60000);
  if (min <= 0) return "";
  if (min >= 1440) return `em ${Math.floor(min / 1440)} d ${Math.floor((min % 1440) / 60)} h`;
  return min >= 60 ? `em ${Math.floor(min / 60)} h ${min % 60} min` : `em ${min} min`;
}
function duracao(seg: number): string {
  const min = Math.floor(seg / 60);
  if (min < 1) return "menos de 1 min";
  if (min >= 1440) return `${Math.floor(min / 1440)} d ${Math.floor((min % 1440) / 60)} h`;
  return min >= 60 ? `${Math.floor(min / 60)} h ${min % 60} min` : `${min} min`;
}
const contagem = (criticas: number, avisos: number) =>
  [criticas ? `${criticas} ${criticas === 1 ? "crítica" : "críticas"}` : "", avisos ? `${avisos} ${avisos === 1 ? "aviso" : "avisos"}` : ""].filter(Boolean).join(" · ");
function amostra(v: number[], n: number): number[] {
  if (v.length <= n) return v;
  return Array.from({ length: n }, (_, i) => v[Math.round((i * (v.length - 1)) / (n - 1))]);
}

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

// ---------- peças visuais comuns ----------
const rotuloCls = "text-[11px] font-semibold uppercase leading-none tracking-[0.07em] text-muted";

/** Controle segmentado: fundo elevado, opção ativa no tom do painel. */
function Seg<T extends string | number>({ opcoes, valor: atual, onChange, rotulo, aba = false }: { opcoes: readonly (readonly [T, string])[]; valor: T; onChange: (v: T) => void; rotulo: string; aba?: boolean }) {
  return (
    <div role={aba ? "tablist" : "group"} aria-label={rotulo} className="inline-flex max-w-full overflow-x-auto rounded-lg border border-line bg-raised p-[3px]">
      {opcoes.map(([v, l]) => (
        <button key={String(v)} type="button" role={aba ? "tab" : undefined} aria-selected={aba ? atual === v : undefined} aria-pressed={aba ? undefined : atual === v}
          onClick={() => onChange(v)}
          className={`whitespace-nowrap rounded-md px-2.5 py-1 text-[12.5px] ${atual === v ? "bg-panel text-ink shadow-sm" : "text-muted hover:text-ink"}`}>{l}</button>
      ))}
    </div>
  );
}

function Painel({ titulo, direita, children, className = "" }: { titulo: React.ReactNode; direita?: React.ReactNode; children: React.ReactNode; className?: string }) {
  return (
    <section className={`flex min-w-0 flex-col rounded-xl border border-line bg-raised px-4 py-3.5 ${className}`}>
      <div className="flex flex-wrap items-center justify-between gap-x-3 gap-y-1"><h4 className={rotuloCls}>{titulo}</h4>{direita}</div>
      {children}
    </section>
  );
}

function Spark({ pontos }: { pontos: number[] }) {
  const v = amostra(pontos, 24);
  if (v.length < 2) return null;
  const lo = Math.min(...v), hi = Math.max(...v), r = Math.max(1e-9, hi - lo);
  const d = v.map((p, i) => `${i ? "L" : "M"}${(2 + (i * 88) / (v.length - 1)).toFixed(1)} ${(36 - ((p - lo) / r) * 32).toFixed(1)}`).join(" ");
  return (
    <svg width="92" height="40" viewBox="0 0 92 40" fill="none" aria-hidden className="flex-none">
      <path d={d} stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

/** Indicador com sparkline (acento; âmbar quando ruim). */
function Kpi({ rotulo, valor: v, nota, pontos, ruim }: { rotulo: string; valor: string; nota?: string; pontos?: number[]; ruim?: boolean }) {
  return (
    <div className="flex min-h-[92px] items-end justify-between gap-2 rounded-xl border border-line bg-raised px-4 py-3.5" style={{ color: ruim ? "var(--color-warn)" : "var(--color-accent)" }}>
      <div className="flex min-w-0 flex-col gap-[7px]">
        <span className={rotuloCls}>{rotulo}</span>
        <span className="font-display text-[28px] font-semibold leading-none text-ink">{v}</span>
        {nota && <span className="truncate font-mono text-[11px] leading-none" title={nota}>{nota}</span>}
      </div>
      {pontos && <Spark pontos={pontos} />}
    </div>
  );
}

// ---------- gráfico de linha com a faixa normal (SVG próprio) ----------
function Linha({ serie }: { serie: Serie }) {
  const pts = serie.pontos.map((p) => ({ t: new Date(p.ts).getTime(), v: p.v }));
  const banda = serie.banda.map((b) => ({ t: new Date(b.ts).getTime(), min: b.min, max: b.max }));
  if (pts.length < 2) return <p className="mt-3 rounded-lg border border-dashed border-line px-3 py-6 text-center text-xs text-faint">Sem dados neste período.</p>;
  const W = 640, H = 170;
  const t0 = pts[0].t, t1 = pts[pts.length - 1].t || t0 + 1;
  const ys = [...pts.map((p) => p.v), ...banda.flatMap((b) => [b.min, b.max]), ...(serie.limiteFixo !== null && !banda.length ? [serie.limiteFixo] : [])];
  const lo = Math.min(0, ...ys), hi = Math.max(...ys, 1);
  const x = (t: number) => ((t - t0) / Math.max(1, t1 - t0)) * W;
  const y = (v: number) => 8 + (1 - (v - lo) / Math.max(1e-9, hi - lo)) * (H - 16);
  const linha = pts.map((p, i) => `${i ? "L" : "M"}${x(p.t).toFixed(1)},${y(p.v).toFixed(1)}`).join(" ");
  const area = banda.length > 1
    ? `${banda.map((b, i) => `${i ? "L" : "M"}${x(b.t).toFixed(1)},${y(b.max).toFixed(1)}`).join(" ")} ${[...banda].reverse().map((b) => `L${x(b.t).toFixed(1)},${y(b.min).toFixed(1)}`).join(" ")}Z`
    : "";
  const pico = pts.reduce((a, p) => (p.v > a.v ? p : a), pts[0]);
  const bandaPico = banda.length ? banda.reduce((a, b) => (Math.abs(b.t - pico.t) < Math.abs(a.t - pico.t) ? b : a), banda[0]) : null;
  const foraDaFaixa = bandaPico ? pico.v > bandaPico.max : serie.limiteFixo !== null && pico.v > serie.limiteFixo;
  const px = (x(pico.t) / W) * 100, py = (y(pico.v) / H) * 100;
  return (
    <>
      <div className="relative mt-2.5 h-[170px] min-h-0 flex-1">
        <svg width="100%" height="100%" viewBox={`0 0 ${W} ${H}`} preserveAspectRatio="none" className="block" role="img" aria-label={`${serie.rotulo}: ${pts.length} pontos${banda.length ? ", com a faixa normal" : ""}`}>
          <path d={`M0 1H${W}M0 ${H / 3}H${W}M0 ${(2 * H) / 3}H${W}M0 ${H - 1}H${W}`} style={{ stroke: "var(--color-line)", strokeWidth: 1 }} vectorEffect="non-scaling-stroke" />
          {area && <path d={area} style={{ fill: "var(--color-accent-soft)", opacity: 0.8 }} />}
          {!banda.length && serie.limiteFixo !== null && (
            <path d={`M0 ${y(serie.limiteFixo)}H${W}`} style={{ stroke: "var(--color-warn)", strokeDasharray: "4 4", strokeWidth: 1.5 }} fill="none" vectorEffect="non-scaling-stroke" />
          )}
          <path d={linha} fill="none" style={{ stroke: "var(--color-accent)", strokeWidth: 2 }} strokeLinejoin="round" vectorEffect="non-scaling-stroke" />
        </svg>
        <span aria-hidden className="absolute h-2.5 w-2.5 -translate-x-1/2 -translate-y-1/2 rounded-full" style={{ left: `${px}%`, top: `${py}%`, background: foraDaFaixa ? "var(--color-danger)" : "var(--color-accent)" }} />
        <span className="absolute rounded-md border border-line bg-panel px-2 py-1 font-mono text-[11px] leading-none" style={{ left: `${Math.min(px, 70)}%`, top: 2, marginLeft: 14, color: foraDaFaixa ? "var(--color-danger)" : "var(--color-muted)" }}>
          pico {valor(pico.v, serie.unidade)} · {hm(new Date(pico.t).toISOString())}
        </span>
      </div>
      <div className="mt-2 flex justify-between font-mono text-[11px] leading-none text-faint"><span>{hm(new Date(t0).toISOString())}</span><span>agora</span></div>
    </>
  );
}

// ---------- cobertura monitorada ----------
const AREAS: { nome: string; icone: string; desc: string; no: string }[] = [
  { nome: "Servidor", icone: "server", desc: "CPU · RAM · disco · rede", no: "api" },
  { nome: "Aplicação", icone: "codigo", desc: "req/min · latência · erros 5xx", no: "cliente" },
  { nome: "Provedores de IA", icone: "robot", desc: "tokens · custo · erros por provedor", no: "ia" },
  { nome: "WhatsApp", icone: "whatsapp", desc: "mensagens enviadas e recebidas · falhas", no: "whatsapp" },
  { nome: "Servidores MCP", icone: "mcps", desc: "chamadas · erros · aprovações", no: "mcp" },
  { nome: "Banco de dados", icone: "database", desc: "conexões · consultas · lentas · tamanho", no: "banco" },
  { nome: "Lembretes e agenda", icone: "lembretes", desc: "disparos · falhas", no: "lembretes" },
  { nome: "Evoluções de código", icone: "git", desc: "pedidos em andamento · falhas", no: "evolucoes" },
];

function Cobertura({ nos }: { nos: Record<string, No> }) {
  return (
    <Painel titulo={`O que está sendo monitorado · ${AREAS.length} áreas`}>
      <div className="mt-3 grid gap-2.5 sm:grid-cols-2 xl:grid-cols-4">
        {AREAS.map((a) => {
          const e = nos[a.no]?.estado ?? "sem_dados";
          return (
            <div key={a.nome} className="flex flex-col gap-2 rounded-[10px] border border-line bg-panel p-3">
              <div className="flex items-center gap-2 text-[12.5px] font-semibold">
                <span style={{ color: ESTADO_COR[e] }}><Icon name={a.icone} className="h-[15px] w-[15px]" /></span>
                {a.nome}
                <span className="ml-auto h-2 w-2 rounded-full" style={{ background: ESTADO_COR[e] }} role="img" aria-label={ESTADO_TXT[e]} title={ESTADO_TXT[e]} />
              </div>
              <span className="font-mono text-[11px] leading-normal text-muted">{a.desc}</span>
            </div>
          );
        })}
      </div>
    </Painel>
  );
}

// ---------- detalhe do nó ----------
function DetalheNo({ id, nome, nos, onBack, onChanged }: { id: string; nome: string; nos: Record<string, No>; onBack: () => void; onChanged: () => void }) {
  const [horas, setHoras] = useState(6);
  const [d, setD] = useState<Detalhe | null>(null);
  const [serieId, setSerieId] = useState<string | null>(null);
  const { busy, msg, setMsg, run } = useAction();
  const load = useCallback(async () => setD(await api<Detalhe>(`metricas/no/${id}?horas=${horas}`)), [id, horas]);
  useEffect(() => { load().catch((e: Error) => setMsg({ kind: "err", text: e.message })); }, [load, setMsg]);
  const emAberto = d?.anomalias.filter((a) => a.estado === "aberta") ?? [];
  const criticas = emAberto.filter((a) => a.severidade === "critico").length;
  const principal = d ? d.series.find((s) => s.id === serieId) ?? d.series.find((s) => s.banda.length) ?? d.series[0] : undefined;
  return (
    <div className="space-y-3">
      <div className="flex flex-wrap items-center gap-3">
        <button type="button" onClick={onBack} className="font-mono text-[11px] text-accent hover:underline">← Fluxo ao vivo</button>
        <h1 className="font-display text-xl font-semibold leading-none">{nome}</h1>
        {emAberto.length > 0 && <Badge tone={criticas ? "danger" : "warn"}>{contagem(criticas, emAberto.length - criticas)}</Badge>}
        <Seg rotulo="Período" valor={horas} onChange={setHoras} opcoes={[[1, "1 h"], [6, "6 h"], [24, "24 h"], [168, "7 dias"]] as const} />
      </div>
      <Notice msg={msg} onClose={() => setMsg(null)} />
      {!d ? <p className="text-sm text-faint">Carregando…</p> : (
        <>
          {d.series.length > 0 && (
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
              {d.series.slice(0, 4).map((s) => {
                const vs = s.pontos.map((p) => p.v);
                const pico = vs.length ? Math.max(...vs) : null;
                return (
                  <Kpi key={s.id} rotulo={s.rotulo} valor={valor(s.ultimo, s.unidade)} nota={pico !== null ? `pico ${valor(pico, s.unidade)}` : undefined} pontos={vs}
                    ruim={d.anomalias.some((a) => a.serie === s.id && a.estado === "aberta")} />
                );
              })}
            </div>
          )}
          <div className="grid gap-3 lg:grid-cols-[1.6fr_1fr]">
            {principal && (
              <Painel titulo={`${principal.rotulo} · contra a faixa normal`}
                direita={d.series.length > 1 ? (
                  <select aria-label="Série do gráfico" className={`${inputCls} !w-auto !py-1 text-xs`} value={principal.id} onChange={(e) => setSerieId(e.target.value)}>
                    {d.series.map((s) => <option key={s.id} value={s.id}>{s.rotulo}</option>)}
                  </select>
                ) : undefined}>
                <Linha serie={principal} />
                <p className="mt-2 text-[11px] text-faint">
                  {["whatsapp.conexao", "api.saude", "db.saude"].includes(principal.id)
                    ? "Verificação de estado: 1 = normal, 0 = em erro (desconectado, no caso do WhatsApp)."
                    : principal.aprendendo
                    ? `Faixa normal em aprendizado (poucos dias comparáveis): vale só o limite fixo${principal.limiteFixo !== null ? ` de ${nf.format(principal.limiteFixo)} ${principal.unidade}` : " (esta série não tem limite fixo)"}.`
                    : "Área azul = o que é normal no mesmo dia da semana e hora (feriado conta como domingo)."}
                </p>
              </Painel>
            )}
            <Painel titulo="Anomalias detectadas" direita={<span className="font-mono text-[11px] leading-none text-faint">deste serviço</span>} className="gap-2.5">
              <div className="mt-2.5">
                {d.anomalias.length === 0 ? <Empty>Nenhuma anomalia registrada neste serviço.</Empty> : (
                  <ListaAnomalias itens={d.anomalias} admin busy={busy} run={run} onChanged={async () => { await load(); onChanged(); }} />
                )}
              </div>
            </Painel>
          </div>
          <Cobertura nos={nos} />
        </>
      )}
    </div>
  );
}

// ---------- anomalias ----------
function DetalheAnomalia({ a }: { a: Anomalia }) {
  const d = a.detalhe;
  const estado = a.base === "estado";
  const esperado = estado ? (a.serie === "whatsapp.conexao" ? "conectado" : "sem erro") : a.base === "limite"
    ? (a.esperado === null ? "sem volume esperado (base fraca)" : `até ${valor(a.esperado, a.unidade)}`)
    : d.faixaMin !== null && d.faixaMax !== null ? `de ${valor(d.faixaMin, a.unidade)} a ${valor(d.faixaMax, a.unidade)}`
      : valor(a.esperado, a.unidade);
  const itens: [string, string][] = [
    ["Métrica", a.rotulo],
    ["Valor atual", estado
      ? (a.estado === "resolvida" ? "—" : d.atual === null ? "sem leitura" : d.atual < 1 ? a.comparacao : "normalizado")
      : a.estado === "resolvida" ? `— (último fora: ${valor(a.valor, a.unidade)})` : valor(d.atual, a.unidade)],
    ["Faixa esperada", esperado],
    ["Direção", estado ? "—" : d.parada ? "abaixo (parada)" : d.acima ? "acima" : "abaixo"],
    ["Base usada", estado ? "estado (verificação direta)" : a.base === "limite" ? "limite fixo" : "estatística do mesmo dia e hora"],
    ["Datas comparáveis", d.datas === null ? "—" : String(d.datas)],
    ["Feriado", d.feriado ? "sim" : "não"],
    ["Gravidade", SEV_TXT[a.severidade] + (a.gravidadeIncidente !== a.severidade ? ` (incidente: ${SEV_TXT[a.gravidadeIncidente]})` : "")],
    ["Início", fmt(a.inicio)],
    ["Fim", d.fim ? fmt(d.fim) : "em andamento"],
    ["Duração", duracao(d.duracaoS)],
  ];
  return (
    <details className="mt-1.5">
      <summary className="cursor-pointer text-xs text-accent">Detalhes</summary>
      <dl className="mt-1.5 grid grid-cols-[auto_1fr] gap-x-3 gap-y-1 text-xs">
        {itens.map(([k, v]) => <div key={k} className="contents"><dt className="text-faint">{k}</dt><dd className="min-w-0 text-muted">{v}</dd></div>)}
      </dl>
    </details>
  );
}

function ListaAnomalias({ itens, admin, busy, run, onChanged }: {
  itens: Anomalia[]; admin: boolean; busy: boolean; run: <T>(fn: () => Promise<T>, ok?: string) => Promise<T | undefined>; onChanged: () => void;
}) {
  // cascata: o efeito aparece logo abaixo da origem, recuado
  const presentes = new Set(itens.map((a) => a.id));
  const efeito = (a: Anomalia) => a.raizId !== null && presentes.has(a.raizId);
  const ordenados = itens.filter((a) => !efeito(a)).flatMap((r) => [r, ...itens.filter((a) => a.raizId === r.id)]);
  return (
    <ul className="space-y-2.5">
      {ordenados.map((a) => (
        <li key={a.id} className={`flex gap-3 rounded-[10px] border border-line bg-panel p-3 ${efeito(a) ? "ml-6" : ""}`}>
          <span aria-hidden className="w-[3px] flex-none rounded-sm" style={{ background: SEV_COR[a.severidade] }} />
          <div className="min-w-0 flex-1">
            <div className="flex flex-wrap items-center gap-2">
              <Badge tone={SEV_TOM[a.severidade]}>{SEV_TXT[a.severidade]}</Badge>
              {a.detalhe.baseFraca && <Badge>Base fraca</Badge>}
              <Badge tone={a.estado === "aberta" ? "danger" : a.estado === "observando" ? "warn" : "accent"}>{EST_TXT[a.estado]}</Badge>
              <span className="text-[13px] font-semibold">{a.rotulo}</span>
              <span className="ml-auto font-mono text-[11px] text-faint">desde {fmt(a.inicio)}</span>
            </div>
            <p className="mt-1.5 text-[12.5px] leading-snug text-muted">
              {a.base !== "estado" && <><span className="font-mono text-ink">{valor(a.valor, a.unidade)}</span> · </>}{a.comparacao}
              <span className="text-faint">{a.base === "limite" ? " (limite fixo)" : ""} · {duracao(a.detalhe.duracaoS)}</span>
            </p>
            {efeito(a) && <p className="mt-0.5 text-xs text-muted">Efeito em cascata de: {itens.find((o) => o.id === a.raizId)?.rotulo}.</p>}
            <DetalheAnomalia a={a} />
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
          </div>
        </li>
      ))}
    </ul>
  );
}

function AbaAnomalias({ fluxo, nos, onChanged }: { fluxo: Fluxo | null; nos: Record<string, No>; onChanged: () => void }) {
  const [filtro, setFiltro] = useState<"ativas" | "resolvidas">("ativas");
  const [itens, setItens] = useState<Anomalia[] | null>(null);
  const { busy, msg, setMsg, run } = useAction();
  const load = useCallback(async () => setItens(await api<Anomalia[]>(`metricas/anomalias?filtro=${filtro}`)), [filtro]);
  useEffect(() => { load().catch((e: Error) => setMsg({ kind: "err", text: e.message })); }, [load, setMsg]);
  return (
    <div className="space-y-3">
      <Notice msg={msg} onClose={() => setMsg(null)} />
      {fluxo?.aprendendo && <Aprendendo />}
      <Seg rotulo="Filtro" valor={filtro} onChange={setFiltro} opcoes={[["ativas", "Ativas"], ["resolvidas", "Resolvidas"]] as const} />
      <Painel titulo="Anomalias detectadas">
        <div className="mt-3">
          {!itens ? <p className="text-sm text-faint">Carregando…</p> : itens.length === 0
            ? <Empty>{filtro === "ativas" ? "Nenhuma anomalia ativa. Tudo dentro do normal." : "Nenhuma anomalia resolvida ainda."}</Empty>
            : <ListaAnomalias itens={itens} admin busy={busy} run={run} onChanged={async () => { await load(); onChanged(); }} />}
        </div>
      </Painel>
      <Cobertura nos={nos} />
    </div>
  );
}

function Aprendendo() {
  return (
    <p className="rounded-xl bg-accent-soft px-3.5 py-2.5 text-xs leading-snug text-ink">
      Faixa normal em aprendizado: enquanto não houver dias suficientes para comparar (padrão: 3 ocorrências do mesmo dia da semana e hora), só valem os limites fixos e as verificações de estado (WhatsApp, API e banco). Feriados contam como domingo.
    </p>
  );
}

// ---------- fluxo ao vivo ----------
// Medidas do diagrama de referência (px): área interna 1096 × 322, deslocada 32 px.
const INTERNA_W = 1096, ALTURA = 322, DESLOC = 32;
const TRILHAS: { id: string; d: string; alvo: string; dur: number; atraso: number }[] = [
  { id: "w1", d: "M136 161 H264", alvo: "proxy", dur: 1.6, atraso: 0 },
  { id: "w2", d: "M336 161 H488", alvo: "api", dur: 2, atraso: 0 },
  { id: "w3", d: "M592 161 H700 Q710 161 710 151 V54 Q710 44 720 44 H866", alvo: "ia", dur: 2.6, atraso: 0 },
  { id: "w4", d: "M592 161 H700 Q710 161 710 151 V132 Q710 122 720 122 H866", alvo: "whatsapp", dur: 2.2, atraso: 0.5 },
  { id: "w5", d: "M592 161 H700 Q710 161 710 171 V190 Q710 200 720 200 H866", alvo: "mcp", dur: 3.4, atraso: 0 },
  { id: "w6", d: "M592 161 H700 Q710 161 710 171 V268 Q710 278 720 278 H866", alvo: "banco", dur: 2, atraso: 0.3 },
];
const PONTOS_SOLDA: [number, number, number][] = [[136, 161, 4], [264, 161, 4], [336, 161, 4], [488, 161, 4], [592, 161, 4], [710, 161, 5], [866, 44, 4], [866, 122, 4], [866, 200, 4], [866, 278, 4]];
const SERVICOS: { id: string; top: number; lat: number }[] = [
  { id: "ia", top: 14, lat: 26 }, { id: "whatsapp", top: 92, lat: 104 }, { id: "mcp", top: 170, lat: 182 }, { id: "banco", top: 248, lat: 260 },
];

function resumo(n: No | undefined): string {
  if (!n) return "—";
  return n.temValor ? valor(n.metrica.valor, n.metrica.unidade) : "Sem dados";
}

function Bloco({ n, grande, left, top, onOpen }: { n: No | undefined; grande?: boolean; left: number; top: number; onOpen: (id: string) => void }) {
  if (!n) return null;
  const cor = ESTADO_COR[n.estado];
  const lado = grande ? 104 : 72;
  return (
    <button type="button" onClick={() => onOpen(n.id)} aria-label={`${n.rotulo}: ${ESTADO_TXT[n.estado]}. Abrir detalhe`}
      className="absolute flex w-[160px] flex-col items-center gap-2 text-center" style={{ left, top }}>
      <span className="grid place-items-center border"
        style={{
          width: lado, height: lado, borderRadius: grande ? 28 : 20, color: cor,
          borderColor: grande ? "var(--color-accent)" : "var(--color-line)",
          background: grande ? "color-mix(in srgb, var(--color-accent) 12%, var(--color-raised))" : "var(--color-raised)",
          boxShadow: grande
            ? "0 0 36px color-mix(in srgb, var(--color-accent) 38%, transparent), 0 0 0 8px color-mix(in srgb, var(--color-accent) 8%, transparent)"
            : "0 0 0 6px color-mix(in srgb, var(--color-accent) 7%, transparent)",
        }}>
        <Icon name={NO_ICONE[n.id]} className={grande ? "h-11 w-11" : "h-[30px] w-[30px]"} />
      </span>
      <span className="font-semibold leading-none text-ink" style={{ fontSize: grande ? 14 : 13 }}>{n.rotulo}</span>
      <span className="font-mono text-[11px] leading-none text-faint">{resumo(n)}</span>
    </button>
  );
}

type Extras = { reqMin: Serie | undefined; p95: Serie | undefined; err5xx: Serie | undefined; iaLat: Serie | undefined; tokens: Consumo | null };

function FluxoSvg({ nos, extras, onOpen, reduzido, largura }: { nos: Record<string, No>; extras: Extras; onOpen: (id: string) => void; reduzido: boolean; largura: number }) {
  const s = Math.min(1, Math.max(0.5, (largura - 2) / (INTERNA_W + 2 * DESLOC)));
  const ver = (id: string) => nos[id]?.estado ?? "sem_dados";
  return (
    <div className="relative mx-0 overflow-hidden rounded-[14px] border border-line bg-ground"
      style={{ height: ALTURA * s, backgroundImage: "radial-gradient(var(--color-line) 1px, transparent 1.2px)", backgroundSize: "22px 22px" }}>
      <span className="absolute left-4 top-3.5 font-mono text-[11px] leading-none tracking-[0.07em] text-faint">FLUXO DA REQUISIÇÃO · ÚLTIMOS 60 S</span>
      <div className="absolute right-4 top-3.5 flex gap-3.5 font-mono text-[11px] leading-none text-faint">
        <span className="inline-flex items-center gap-1.5"><i className="h-[7px] w-[7px] rounded-full" style={{ background: "var(--color-accent)" }} />saudável</span>
        <span className="inline-flex items-center gap-1.5"><i className="h-[7px] w-[7px] rounded-full" style={{ background: "var(--color-warn)" }} />lento</span>
      </div>
      <div className="absolute top-0" style={{ left: DESLOC * s, width: INTERNA_W, height: ALTURA, transform: `scale(${s})`, transformOrigin: "0 0" }}>
        <svg width={INTERNA_W} height={ALTURA} viewBox={`0 0 ${INTERNA_W} ${ALTURA}`} className="absolute left-0 top-0" role="group" aria-label="Fluxo de uma requisição: cliente, proxy, servidor e serviços">
          <defs>
            <filter id="metricas-brilho" x="-50%" y="-50%" width="200%" height="200%"><feGaussianBlur stdDeviation="3" result="b" /><feMerge><feMergeNode in="b" /><feMergeNode in="SourceGraphic" /></feMerge></filter>
          </defs>
          {TRILHAS.map((t) => <path key={`b-${t.id}`} d={t.d} fill="none" stroke="var(--color-line)" strokeWidth="3" strokeLinecap="round" />)}
          {TRILHAS.map((t) => {
            const e = ver(t.alvo);
            return <path key={t.id} id={`metricas-${t.id}`} d={t.d} fill="none" stroke={ESTADO_COR[e]} strokeOpacity={e === "sem_dados" ? 0.4 : 0.7} strokeWidth="2" strokeLinecap="round" className="metricas-trilha" />;
          })}
          {PONTOS_SOLDA.map(([cx, cy, r]) => <circle key={`${cx}-${cy}`} cx={cx} cy={cy} r={r} fill="var(--color-panel)" stroke="var(--color-accent)" strokeWidth="2" />)}
          {!reduzido && (
            <g filter="url(#metricas-brilho)">
              {TRILHAS.filter((t) => ver(t.alvo) !== "sem_dados").flatMap((t) => (t.id === "w1" || t.id === "w2" ? [0, t.dur / 2] : [t.atraso]).map((b) => (
                <circle key={`${t.id}-${b}`} r="4" fill={ESTADO_COR[ver(t.alvo)]}>
                  <animateMotion dur={`${t.dur}s`} begin={`${b}s`} repeatCount="indefinite"><mpath href={`#metricas-${t.id}`} /></animateMotion>
                </circle>
              )))}
            </g>
          )}
        </svg>
        <Bloco n={nos.cliente} left={20} top={125} onOpen={onOpen} />
        <Bloco n={nos.proxy} left={220} top={125} onOpen={onOpen} />
        <Bloco n={nos.api} grande left={460} top={109} onOpen={onOpen} />
        <span className="absolute whitespace-nowrap rounded-md border border-line bg-panel px-2 py-1 font-mono text-[11px] leading-none text-muted" style={{ left: 152, top: 130 }}>HTTPS · {resumo(nos.cliente)}</span>
        <span className="absolute whitespace-nowrap rounded-md border border-line bg-panel px-2 py-1 font-mono text-[11px] leading-none text-muted" style={{ left: 362, top: 130 }}>proxy · {resumo(nos.proxy)}</span>
        {SERVICOS.map(({ id, lat }) => (
          <span key={`lat-${id}`} className="absolute font-mono text-[11px] leading-none" style={{ left: 728, top: lat, color: ver(id) === "lento" ? "var(--color-warn)" : ver(id) === "erro" ? "var(--color-danger)" : "var(--color-faint)" }}>
            {id === "ia" ? ms(extras.iaLat?.ultimo) : resumo(nos[id])}
          </span>
        ))}
        {SERVICOS.map(({ id, top }) => <CartaoServico key={id} n={nos[id]} style={{ left: 866, top, width: 208, height: 60 }} onOpen={onOpen} />)}
      </div>
    </div>
  );
}

/** Cartão de serviço: bloco de ícone, nome, métrica em mono e ponto de saúde com brilho. */
function CartaoServico({ n, style, onOpen, className = "" }: { n: No | undefined; style?: React.CSSProperties; onOpen: (id: string) => void; className?: string }) {
  if (!n) return null;
  const cor = ESTADO_COR[n.estado];
  return (
    <button type="button" onClick={() => onOpen(n.id)} aria-label={`${n.rotulo}: ${ESTADO_TXT[n.estado]}. Abrir detalhe`} style={style}
      className={`flex items-center gap-2.5 rounded-xl border border-line bg-raised py-0 pl-3 pr-3.5 text-left ${style ? "absolute" : ""} ${className}`}>
      <span className="grid h-9 w-9 flex-none place-items-center rounded-[10px]" style={{ background: estadoSuave(n.estado), color: cor }}><Icon name={NO_ICONE[n.id]} className="h-[18px] w-[18px]" /></span>
      <span className="flex min-w-0 flex-1 flex-col gap-[5px]">
        <span className="truncate text-[13px] font-semibold leading-none text-ink">{n.rotulo}</span>
        <span className="truncate font-mono text-[11px] leading-none text-muted" title={`${n.metrica.rotulo}: ${resumo(n)}`}>{resumo(n)}</span>
      </span>
      <span className="h-2 w-2 flex-none rounded-full" style={{ background: cor, boxShadow: n.estado === "sem_dados" ? undefined : `0 0 8px ${cor}` }} role="img" aria-label={ESTADO_TXT[n.estado]} />
    </button>
  );
}

/** Celular: o mesmo fluxo na vertical (trilha à esquerda, cartões à direita). */
function FluxoVertical({ nos, onOpen, reduzido }: { nos: Record<string, No>; onOpen: (id: string) => void; reduzido: boolean }) {
  const ordem = ["cliente", "proxy", "api", "ia", "whatsapp", "mcp", "banco"].filter((id) => nos[id]);
  return (
    <div className="relative">
      <div aria-hidden className="absolute bottom-[26px] left-[18px] top-[26px] w-1">
        <svg width="4" height="100%" className="absolute inset-0"><line x1="2" y1="0" x2="2" y2="100%" stroke="var(--color-line)" strokeWidth="3" strokeLinecap="round" /><line x1="2" y1="0" x2="2" y2="100%" stroke="var(--color-accent)" strokeOpacity="0.7" strokeWidth="2" className="metricas-trilha" /></svg>
        {!reduzido && <span className="metricas-pkt-v absolute -left-[2px] h-2 w-2 rounded-full bg-accent" style={{ boxShadow: "0 0 8px var(--color-accent)" }} />}
      </div>
      <ol className="flex flex-col gap-2.5">
        {ordem.map((id) => {
          const n = nos[id];
          const cor = ESTADO_COR[n.estado];
          return (
            <li key={id} className="relative h-[52px]">
              <span aria-hidden className="absolute left-5 top-1/2 h-[3px] w-7 -translate-y-1/2 bg-line" />
              <span aria-hidden className="absolute left-5 top-1/2 h-2 w-2 -translate-x-1/2 -translate-y-1/2 rounded-full border-2 border-accent bg-panel" />
              <button type="button" onClick={() => onOpen(id)} aria-label={`${n.rotulo}: ${ESTADO_TXT[n.estado]}. Abrir detalhe`}
                className="absolute inset-y-0 left-12 right-0 flex items-center gap-2.5 rounded-xl border border-line bg-raised px-3 text-left"
                style={id === "api" ? { borderColor: "var(--color-accent)", boxShadow: "0 0 22px color-mix(in srgb, var(--color-accent) 28%, transparent)" } : undefined}>
                <span className="grid h-[34px] w-[34px] flex-none place-items-center rounded-[10px]" style={{ background: estadoSuave(n.estado), color: cor }}><Icon name={NO_ICONE[id]} className="h-[17px] w-[17px]" /></span>
                <span className="flex min-w-0 flex-1 flex-col gap-[5px]">
                  <span className="truncate text-[13px] font-semibold leading-none text-ink">{n.rotulo}</span>
                  <span className="truncate font-mono text-[11px] leading-none text-muted">{resumo(n)}</span>
                </span>
                <span className="h-2 w-2 flex-none rounded-full" style={{ background: cor, boxShadow: n.estado === "sem_dados" ? undefined : `0 0 8px ${cor}` }} role="img" aria-label={ESTADO_TXT[n.estado]} />
              </button>
            </li>
          );
        })}
      </ol>
    </div>
  );
}

/** Requisições por minuto (área + linha) e latência por etapa. */
function GraficosFluxo({ extras }: { extras: Extras }) {
  const req = extras.reqMin;
  const vs = req?.pontos.map((p) => p.v) ?? [];
  const pico = req && req.pontos.length ? req.pontos.reduce((a, p) => (p.v > a.v ? p : a), req.pontos[0]) : null;
  const W = 640, H = 150;
  let linha = "";
  if (req && req.pontos.length > 1) {
    const t0 = new Date(req.pontos[0].ts).getTime(), t1 = new Date(req.pontos[req.pontos.length - 1].ts).getTime();
    const hi = Math.max(...vs, 1);
    linha = req.pontos.map((p, i) => `${i ? "L" : "M"}${(((new Date(p.ts).getTime() - t0) / Math.max(1, t1 - t0)) * W).toFixed(1)} ${(6 + (1 - p.v / hi) * (H - 12)).toFixed(1)}`).join(" ");
  }
  const etapas: { nome: string; ms: number | null | undefined; atencao?: boolean }[] = [
    { nome: "Proxy / TLS", ms: null }, { nome: "Banco", ms: null }, { nome: "Geomis API", ms: extras.p95?.ultimo },
    { nome: "WhatsApp", ms: null }, { nome: "MCPs", ms: null }, { nome: "Provedores IA", ms: extras.iaLat?.ultimo },
  ];
  const maximo = Math.max(1, ...etapas.map((e) => (e.ms && e.ms > 0 ? e.ms : 0)));
  return (
    <div className="grid gap-3 lg:grid-cols-[1.5fr_1fr]">
      <Painel titulo="Requisições por minuto" direita={pico ? <span className="font-mono text-[11px] leading-none text-faint">pico {nf.format(pico.v)}/min às {hm(pico.ts)}</span> : undefined}>
        <div className="mt-2.5 h-[150px]">
          {linha ? (
            <svg width="100%" height="100%" viewBox={`0 0 ${W} ${H}`} preserveAspectRatio="none" className="block" role="img" aria-label="Requisições por minuto na última hora">
              <defs><linearGradient id="metricas-area" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stopColor="var(--color-accent)" stopOpacity=".35" /><stop offset="1" stopColor="var(--color-accent)" stopOpacity="0" /></linearGradient></defs>
              <path d={`M0 1H${W}M0 50H${W}M0 100H${W}M0 ${H - 1}H${W}`} style={{ stroke: "var(--color-line)", strokeWidth: 1 }} vectorEffect="non-scaling-stroke" />
              <path d={`${linha} V${H} H0 Z`} fill="url(#metricas-area)" />
              <path d={linha} fill="none" style={{ stroke: "var(--color-accent)", strokeWidth: 2 }} strokeLinejoin="round" vectorEffect="non-scaling-stroke" />
            </svg>
          ) : <p className="grid h-full place-items-center rounded-lg border border-dashed border-line text-xs text-faint">Sem dados neste período.</p>}
        </div>
        <div className="mt-2 flex justify-between font-mono text-[11px] leading-none text-faint"><span>−60 min</span><span>−45</span><span>−30</span><span>−15</span><span>agora</span></div>
      </Painel>
      <Painel titulo="Latência por etapa · atual">
        <div className="mt-4 flex flex-1 flex-col justify-center gap-[13px]">
          {etapas.map((e) => (
            <div key={e.nome} className="grid grid-cols-[92px_1fr_56px] items-center gap-2.5 text-[12.5px] text-muted">
              <span>{e.nome}</span>
              <i className="relative block h-2 rounded bg-line"><u className="absolute inset-y-0 left-0 rounded no-underline" style={{ width: `${e.ms && e.ms > 0 ? Math.max(3, (e.ms / maximo) * 100) : 0}%`, background: "var(--color-accent)" }} /></i>
              <b className="text-right font-mono text-[11px] font-medium text-ink" title={e.ms === null ? "Esta etapa ainda não é medida" : undefined}>{ms(e.ms)}</b>
            </div>
          ))}
        </div>
      </Painel>
    </div>
  );
}

function AbaFluxo({ fluxo, nos, erro, onOpen }: { fluxo: Fluxo | null; nos: Record<string, No>; erro: string | null; onOpen: (id: string) => void }) {
  const { ref, w } = useWidth();
  const reduzido = usePrefersReducedMotion();
  const [det, setDet] = useState<Record<string, Detalhe>>({});
  const [tokens, setTokens] = useState<Consumo | null>(null);
  // Séries curtas (última hora) que alimentam os indicadores e gráficos; atualizam a cada 15 s com a janela visível
  useEffect(() => {
    let vivo = true;
    const carregar = async () => {
      if (document.hidden) return;
      const [a, i, c] = await Promise.all([
        api<Detalhe>("metricas/no/cliente?horas=1").catch(() => null),
        api<Detalhe>("metricas/no/api?horas=1").catch(() => null),
        api<Detalhe>("metricas/no/ia?horas=1").catch(() => null),
      ]);
      const consumo = await api<Consumo>("metricas/ia?periodo=hoje").catch(() => null);
      if (!vivo) return;
      setDet({ ...(a ? { cliente: a } : {}), ...(i ? { api: i } : {}), ...(c ? { ia: c } : {}) });
      setTokens(consumo);
    };
    carregar();
    const t = setInterval(carregar, 15000);
    return () => { vivo = false; clearInterval(t); };
  }, []);
  const serie = (no: string, id: string) => det[no]?.series.find((s) => s.id === id);
  const extras: Extras = { reqMin: serie("cliente", "app.req_min"), p95: serie("api", "app.p95_ms"), err5xx: serie("api", "app.erros_5xx"), iaLat: serie("ia", "ia.latencia_ms"), tokens };
  const pts = (s?: Serie) => s?.pontos.map((p) => p.v);
  const horasTok = tokens?.horas.map((h) => Object.values(h.tokensPorProvedor).reduce((a, b) => a + b, 0));
  const extra = ["lembretes", "evolucoes"].filter((id) => nos[id]);
  return (
    <div className="space-y-3" ref={ref}>
      {erro && <p className="text-sm text-danger">{erro}</p>}
      {fluxo?.aprendendo && <Aprendendo />}
      {!fluxo ? <p className="text-sm text-faint">Carregando…</p> : (
        <>
          {w < 640 ? <FluxoVertical nos={nos} onOpen={onOpen} reduzido={reduzido} /> : <FluxoSvg nos={nos} extras={extras} onOpen={onOpen} reduzido={reduzido} largura={w} />}
          <p className="text-[11px] leading-snug text-faint">O Proxy/TLS é medido pelas requisições que chegam com os cabeçalhos do proxy (X-Forwarded-*): o sistema não enxerga o proxy por dentro.</p>
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
            <Kpi rotulo="Requisições / min" valor={valor(extras.reqMin?.ultimo, "")} nota={pts(extras.reqMin)?.length ? `pico ${nf.format(Math.max(...pts(extras.reqMin)!))}/min na última hora` : "sem dados"} pontos={pts(extras.reqMin)} />
            <Kpi rotulo="Latência p95" valor={ms(extras.p95?.ultimo)} nota="Geomis API · agora" pontos={pts(extras.p95)} />
            <Kpi rotulo="Tokens hoje" valor={tokens ? tok(tokens.tokens) : "—"} nota={tokens ? `${tokens.chamadas} chamadas` : undefined} pontos={horasTok} />
            <Kpi rotulo="Erros 5xx / min" valor={valor(extras.err5xx?.ultimo, "")} nota={extras.err5xx ? "Geomis API · agora" : "sem dados"} pontos={pts(extras.err5xx)} ruim={(extras.err5xx?.ultimo ?? 0) > 0} />
          </div>
          <GraficosFluxo extras={extras} />
          {extra.length > 0 && (
            <div className="grid gap-3 sm:grid-cols-2">
              {extra.map((id) => <CartaoServico key={id} n={nos[id]} onOpen={onOpen} className="h-[60px] w-full" />)}
            </div>
          )}
        </>
      )}
    </div>
  );
}

// ---------- consumo de IA ----------
function Empilhado({ horas, provedores }: { horas: Consumo["horas"]; provedores: string[] }) {
  if (horas.length === 0) return <Empty>Sem dados neste período.</Empty>;
  const totais = horas.map((h) => Object.values(h.tokensPorProvedor).reduce((a, b) => a + b, 0));
  const max = Math.max(1, ...totais);
  return (
    <>
      <div className="mt-3 flex h-[150px] items-end gap-px border-b border-line sm:gap-1" role="img" aria-label={`Tokens por hora, empilhados por provedor: ${horas.length} horas. Máximo ${tok(max)} por hora.`}>
        {horas.map((h, i) => (
          <div key={h.hora} title={`${fmt(h.hora)}: ${tok(totais[i])} tokens`} className="flex h-full min-w-px flex-1 flex-col-reverse gap-px"
            style={i === horas.length - 1 ? { filter: "drop-shadow(0 0 6px var(--color-accent))" } : undefined}>
            {provedores.map((p, k) => {
              const v = h.tokensPorProvedor[p] ?? 0;
              return v ? <span key={p} className="block" style={{ height: `${(v / max) * 100}%`, background: TONS[k % TONS.length] }} /> : null;
            })}
          </div>
        ))}
      </div>
      <div className="mt-2 flex justify-between font-mono text-[11px] leading-none text-faint"><span>{fmt(horas[0].hora)}</span><span>máx. {tok(max)}/h</span><span>{fmt(horas[horas.length - 1].hora)}</span></div>
    </>
  );
}

function CartaoClaudeCode() {
  const [c, setC] = useState<ClaudeCode | null>(null);
  const [erro, setErro] = useState<string | null>(null);
  useEffect(() => { api<ClaudeCode>("metricas/claude-code").then(setC).catch((e: Error) => setErro(e.message)); }, []);
  const barra = (j: Janela | undefined, rotulo: string, extra?: string) => {
    const pct = typeof j?.pct === "number" ? Math.min(100, j.pct) : null;
    const cor = pct !== null && pct >= 90 ? "var(--color-danger)" : pct !== null && pct >= 70 ? "var(--color-warn)" : "var(--color-accent)";
    return (
      <div className="flex min-w-0 flex-col gap-2">
        <div className="flex items-baseline justify-between gap-2 text-[12.5px] text-muted"><span>{rotulo}</span><b className="font-display text-[22px] font-semibold leading-none text-ink">{pct === null ? "—" : `${Math.round(pct)}%`}</b></div>
        <div className="relative h-2 rounded bg-line" role="progressbar" aria-valuenow={pct ?? undefined} aria-valuemin={0} aria-valuemax={100} aria-label={rotulo}>
          <div className="absolute inset-y-0 left-0 rounded" style={{ width: `${pct ?? 0}%`, background: cor, boxShadow: `0 0 8px color-mix(in srgb, ${cor} 50%, transparent)` }} />
        </div>
        <span className="font-mono text-[11px] leading-snug text-faint">{pct === null ? "defina o limite em Ajustes · " : ""}{tok(j?.tokens ?? 0)} tokens{extra ? ` · ${extra}` : ""}</span>
      </div>
    );
  };
  const reset = (j?: Janela) => (j?.reset ? `${j.ativa === false ? "encerrou" : "reseta"} às ${hm(j.reset)}${emFaltam(j.reset) ? ` · ${emFaltam(j.reset)}` : ""}` : undefined);
  return (
    <Painel titulo="Claude Code · limites" direita={<span className="font-mono text-[11px] leading-none text-faint">estimativa</span>}>
      {erro ? <p className="mt-3 text-sm text-danger">{erro}</p> : !c ? <p className="mt-3 text-sm text-faint">Carregando…</p> : c.semDados ? (
        <div className="mt-3"><Empty>Sem dados do Claude Code. {c.motivo}</Empty></div>
      ) : (
        <>
          <div className="mt-3 flex flex-1 flex-col justify-center gap-4">
            {barra(c.sessao, "Sessão de 5 h", reset(c.sessao))}
            {barra(c.semana, "Semana · todos os modelos", c.semana?.reset ? `reseta ${fmt(c.semana.reset)}` : undefined)}
            {barra(c.opus, "Semana · Opus", c.opus ? "mesmo reset da semana" : undefined)}
          </div>
          {c.sessao?.aviso && <p className="mt-3 rounded-lg px-2.5 py-2 text-[11px] leading-snug" style={{ background: "color-mix(in srgb, var(--color-warn) 14%, var(--color-panel))", color: "var(--color-warn)" }}>{c.sessao.aviso}</p>}
          <p className="mt-2 text-[11px] leading-snug text-faint">Estimativa: o servidor soma os tokens dos registros locais do Claude Code. A Anthropic não tem API oficial para a cota; os limites e o reset semanal são os que você informou em Ajustes. O reset da sessão vem da primeira mensagem da janela de 5 h.</p>
        </>
      )}
    </Painel>
  );
}

const DIMENSOES = [["provedores", "Provedor"], ["modelos", "Modelo"], ["origens", "Origem"]] as const;

/** Barras por dia com a linha da média dos 7 dias anteriores; um eixo só (tokens ou custo). */
function GraficoDias({ dias, medida }: { dias: Dia[]; medida: "tokens" | "custo" }) {
  const [sobre, setSobre] = useState<number | null>(null);
  const v = (d: { tokens: number; custoUsd: number }) => (medida === "tokens" ? d.tokens : d.custoUsd);
  const escrever = (n: number) => (medida === "tokens" ? tok(Math.round(n)) : usd(n));
  const max = Math.max(...dias.flatMap((d) => [v(d), d.media7 ? v(d.media7) : 0]), 0) || 1;
  const dm = (iso: string) => `${iso.slice(8, 10)}/${iso.slice(5, 7)}`;
  const linha = dias
    .map((d, i) => (d.media7 ? `${i === 0 || !dias[i - 1].media7 ? "M" : "L"}${i + 0.5} ${(100 - (v(d.media7) / max) * 100).toFixed(2)}` : ""))
    .join(" ");
  const d = dias[sobre ?? dias.length - 1];
  return (
    <div className="mt-3">
      <p className="font-mono text-[11px] text-muted" aria-live="polite">
        {dm(d.data)}: <b className="text-ink">{escrever(v(d))}</b> · média 7 dias anteriores: {d.media7 ? escrever(v(d.media7)) : "—"}
      </p>
      <div className="relative mt-2 h-[150px] border-b border-line" onMouseLeave={() => setSobre(null)}
        role="img" aria-label={`${medida === "tokens" ? "Tokens" : "Custo"} por dia nos últimos ${dias.length} dias, com a média de 7 dias. Máximo ${escrever(max)}. Os valores estão no CSV.`}>
        <div className="flex h-full items-end">
          {dias.map((x, i) => (
            <div key={x.data} className="flex h-full min-w-0 flex-1 items-end px-px" onMouseEnter={() => setSobre(i)} onClick={() => setSobre(i)}>
              <span className="block w-full rounded-t" style={{ height: `${(v(x) / max) * 100}%`, background: "var(--color-accent)", opacity: sobre === null || sobre === i ? 1 : 0.55 }} />
            </div>
          ))}
        </div>
        <svg className="pointer-events-none absolute inset-0 h-full w-full overflow-visible" viewBox={`0 0 ${dias.length} 100`} preserveAspectRatio="none" aria-hidden>
          <path d={linha} fill="none" style={{ stroke: "var(--color-ink)", strokeWidth: 2 }} strokeLinejoin="round" vectorEffect="non-scaling-stroke" />
        </svg>
      </div>
      <div className="mt-2 flex justify-between font-mono text-[11px] leading-none text-faint"><span>{dm(dias[0].data)}</span><span>máx. {escrever(max)}</span><span>hoje</span></div>
      <div className="mt-2 flex gap-3.5 font-mono text-[11px] leading-none text-faint">
        <span className="inline-flex items-center gap-1.5"><i className="h-2 w-2 rounded-sm" style={{ background: "var(--color-accent)" }} />{medida === "tokens" ? "tokens do dia" : "custo do dia"}</span>
        <span className="inline-flex items-center gap-1.5"><i className="h-0.5 w-3" style={{ background: "var(--color-ink)" }} />média de 7 dias</span>
      </div>
    </div>
  );
}

/** Média por dia, gráfico, hoje × média e projeção do mês (REGRAS.md 22.4). Não depende do período escolhido acima. */
function MediaDiaria({ provedor, admin }: { provedor: string; admin: boolean }) {
  const [m, setM] = useState<Media | null>(null);
  const [erro, setErro] = useState<string | null>(null);
  const [dim, setDim] = useState<(typeof DIMENSOES)[number][0]>("provedores");
  const [medida, setMedida] = useState<"tokens" | "custo">("tokens");
  const [escopo, setEscopo] = useState<"meu" | "total">("meu");
  const [modelo, setModelo] = useState("");
  const [origem, setOrigem] = useState("");
  const filtros = useMemo(() => {
    const q = new URLSearchParams();
    if (provedor) q.set("provedor", provedor);
    if (modelo) q.set("modelo", modelo);
    if (origem) q.set("origem", origem);
    if (escopo === "total") q.set("escopo", escopo);
    const s = q.toString();
    return s ? `?${s}` : "";
  }, [provedor, modelo, origem, escopo]);
  useEffect(() => {
    let vivo = true;
    api<Media>(`metricas/ia/media${filtros}`)
      .then((r) => { if (vivo) { setM(r); setErro(null); } })
      .catch((e: Error) => { if (vivo) setErro(e.message); });
    return () => { vivo = false; };
  }, [filtros]);
  const exportar = async () => {
    try {
      const r = await api<{ arquivo: string; conteudo: string }>(`metricas/ia/csv${filtros}`);
      // o BOM faz a planilha ler os acentos
      const url = URL.createObjectURL(new Blob(["\ufeff", r.conteudo], { type: "text/csv;charset=utf-8" }));
      const link = document.createElement("a");
      link.href = url;
      link.download = r.arquivo;
      link.click();
      URL.revokeObjectURL(url);
    } catch (e) {
      setErro((e as Error).message);
    }
  };
  const nome = (n: string) => (dim === "provedores" ? nomeProv(n) : dim === "origens" ? ORIGEM_NOME[n] ?? n : n);
  const celula = (v: Valor, temDado = true) => (
    <td className="py-1.5 text-right font-mono text-xs">{temDado ? <><span className="text-ink">{tok(Math.round(v.tokens))}</span>{v.custoUsd > 0 && <span className="text-faint"> · {usd(v.custoUsd)}</span>}</> : "—"}</td>
  );
  return (
    <Painel titulo={`Média diária de consumo${escopo === "total" ? " · todos os usuários" : ""}`}
      direita={admin ? <Seg rotulo="Consumo de quem" valor={escopo} onChange={(e) => { setEscopo(e); setModelo(""); setOrigem(""); }} opcoes={[["meu", "Meu consumo"], ["total", "Total"]] as const} /> : undefined}>
      <div className="mt-3 flex flex-wrap items-center gap-2">
        <select aria-label="Modelo" className={`${inputCls} !w-auto max-w-full !py-1 text-xs`} value={modelo} onChange={(e) => setModelo(e.target.value)}>
          <option value="">Todos os modelos</option>
          {m?.opcoesModelo.map((o) => <option key={o} value={o}>{o}</option>)}
        </select>
        <select aria-label="Origem" className={`${inputCls} !w-auto !py-1 text-xs`} value={origem} onChange={(e) => setOrigem(e.target.value)}>
          <option value="">Todas as origens</option>
          {m?.opcoesOrigem.map((o) => <option key={o} value={o}>{ORIGEM_NOME[o] ?? o}</option>)}
        </select>
        <Seg rotulo="Medida do gráfico" valor={medida} onChange={setMedida} opcoes={[["tokens", "Tokens"], ["custo", "Custo"]] as const} />
        <span className="flex-1" />
        <Button size="sm" variant="outline" onClick={exportar}>Exportar CSV (30 dias)</Button>
      </div>
      {erro && <p className="mt-3 text-sm text-danger">{erro}</p>}
      {!m ? (!erro && <p className="mt-3 text-sm text-faint">Carregando…</p>) : m.dias.every((d) => d.tokens === 0) ? (
        <div className="mt-3"><Empty>Sem uso nos últimos 30 dias.</Empty></div>
      ) : (
        <>
          <GraficoDias dias={m.dias} medida={medida} />
          <div className="mt-4 flex flex-wrap items-center justify-between gap-2">
            <p className="text-[12.5px] text-muted">
              Projeção do mês: <b className="font-mono text-ink">{m.projecaoMes ? `${tok(Math.round(m.projecaoMes.tokens))} tokens · ${usd(m.projecaoMes.custoUsd)}` : "—"}</b>
              {" "}(até agora: {tok(m.mes.tokens)} tokens · {usd(m.mes.custoUsd)})
            </p>
            <Seg rotulo="Detalhar por" valor={dim} onChange={setDim} opcoes={DIMENSOES} />
          </div>
          <div className="mt-2 overflow-x-auto">
            <table className="w-full min-w-[600px] text-left text-[12.5px] text-muted">
              <thead className="text-[10px] uppercase tracking-[0.07em] text-faint">
                <tr><th className="py-1">{DIMENSOES.find(([k]) => k === dim)![1]}</th><th className="text-right">Hoje</th><th className="text-right">Média 7 dias</th><th className="text-right">Média 30 dias</th><th className="text-right">Hoje × média 7 d</th></tr>
              </thead>
              <tbody>
                {[...m[dim], m.total].map((l, i) => (
                  <tr key={`${i}-${l.nome}`} className={`border-t border-line ${i === m[dim].length ? "font-semibold" : ""}`}>
                    <td className="py-1.5 text-ink">{i === m[dim].length ? "Total" : nome(l.nome)}</td>
                    {celula(l.hoje)}{celula(l.media7, m.dias7 > 0)}{celula(l.media30, m.dias30 > 0)}
                    <td className="text-right font-mono text-xs text-ink">{l.vezes7 === null ? "—" : `${nf.format(l.vezes7)}×`}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <p className="mt-2 text-[11px] leading-snug text-faint">
            Média dos dias completos antes de hoje{m.dias30 < 30 ? ` (há ${m.dias30 === 0 ? "menos de 1 dia" : `${m.dias30} ${m.dias30 === 1 ? "dia" : "dias"}`} de histórico)` : ""}; dias sem uso contam como zero.
            A projeção usa a média de 7 dias nos dias que faltam.{m.custoParcial ? " Há modelos sem preço: o custo está incompleto." : ""}
          </p>
        </>
      )}
    </Painel>
  );
}

const COLS_TABELA = "grid-cols-[minmax(150px,1fr)_100px_70px_100px_44px_130px]";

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
  const totais = c?.horas.map((h) => Object.values(h.tokensPorProvedor).reduce((a, b) => a + b, 0));
  const maiorOrigem = Math.max(1, ...(c?.origens.map((o) => o.tokens) ?? [1]));
  const rotuloPeriodo = periodo === "hoje" ? "hoje" : periodo === "7d" ? "7 dias" : "30 dias";
  return (
    <div className="space-y-3">
      <Notice msg={msg} onClose={() => setMsg(null)} />
      <div className="flex flex-wrap items-center gap-2">
        <Seg rotulo="Período" valor={periodo} onChange={setPeriodo} opcoes={[["hoje", "Hoje"], ["7d", "7 dias"], ["30d", "30 dias"]] as const} />
        <select aria-label="Provedor" className={`${inputCls} !w-auto`} value={provedor} onChange={(e) => setProvedor(e.target.value)}>
          <option value="">Todos os provedores</option>
          {nomes.map((p) => <option key={p} value={p}>{nomeProv(p)}</option>)}
        </select>
        <span className="flex-1" />
        <Link href="/configuracoes" className="inline-flex h-7 items-center rounded-lg border border-line px-3 text-xs font-medium text-ink hover:border-accent">Chaves de IA</Link>
      </div>
      {!c ? <p className="text-sm text-faint">Carregando…</p> : (
        <>
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
            <Kpi rotulo={`Tokens ${rotuloPeriodo}`} valor={tok(c.tokens)} nota={`${tok(c.tokensIn)} entrada · ${tok(c.tokensOut)} saída`} pontos={totais} />
            <Kpi rotulo="Custo estimado" valor={c.custoUsd > 0 || !c.custoParcial ? usd(c.custoUsd) : "—"} nota={c.custoParcial ? "há modelos sem preço (veja Ajustes)" : "calculado com a tabela de preços"} />
            <Kpi rotulo="Provedores ativos" valor={`${c.provedoresAtivos} de ${c.provedores.length}`} nota={`${c.provedores.filter((p) => p.estado === "sem_chave").length} sem chave cadastrada`} />
            <Kpi rotulo="Chamadas com erro" valor={`${c.erros} / ${c.chamadas}`} nota={c.erros ? "veja a coluna Erros" : "nenhuma falha no período"} ruim={c.erros > 0} />
          </div>
          <div className={`grid gap-3 ${admin ? "lg:grid-cols-[1.75fr_1fr]" : ""}`}>
            <Painel titulo={`Por provedor · ${rotuloPeriodo}`} direita={<span className="font-mono text-[11px] leading-none text-faint">somente provedores configurados em Chaves de IA</span>}>
              <div className="mt-2 overflow-x-auto">
                <div className="min-w-[600px]">
                  <div className={`mt-2 grid ${COLS_TABELA} items-center gap-2.5 px-1 py-2 text-[10px] font-semibold uppercase leading-none tracking-[0.07em] text-faint`}>
                    <span>Provedor</span><span>Estado</span><span className="text-right">Tokens</span><span className="text-right">Custo</span><span className="text-right">Erros</span><span>Limite / saldo</span>
                  </div>
                  {c.provedores.map((p) => {
                    const sem = p.estado === "sem_chave";
                    return (
                      <div key={p.provedor} className={`grid ${COLS_TABELA} h-11 items-center gap-2.5 border-t border-line px-1 text-[12.5px] text-muted ${sem ? "opacity-55" : ""}`}>
                        <span className="flex min-w-0 items-center gap-2.5">
                          <span className={`grid h-7 w-7 flex-none place-items-center rounded-lg ${sem ? "border border-dashed border-line bg-raised text-faint" : "bg-accent-soft text-accent"}`}><Icon name={PROV_ICONE[p.provedor] ?? "key"} className="h-[15px] w-[15px]" /></span>
                          <span className="flex min-w-0 flex-col gap-1"><b className="truncate text-[13px] font-semibold leading-none text-ink">{nomeProv(p.provedor)}</b><span className="truncate font-mono text-[10.5px] leading-none text-faint">{sem ? "sem chave" : `${p.chamadas} chamadas`}</span></span>
                        </span>
                        <span>{sem ? <Badge>Sem chave</Badge> : <Badge tone={p.estado === "ativo" ? "accent" : "neutral"}>{p.estado === "ativo" ? "Ativo" : "Sem uso no período"}</Badge>}</span>
                        <span className="text-right font-mono text-xs text-ink">{sem ? "—" : tok(p.tokensIn + p.tokensOut)}</span>
                        <span className="text-right font-mono text-xs text-ink">{sem || p.tokensIn + p.tokensOut === 0 ? "—" : p.custoParcial && p.custoUsd === 0 ? "—" : `${usd(p.custoUsd)}${p.custoEq ? " eq." : ""}`}</span>
                        <span className="text-right font-mono text-xs text-ink">{sem ? "—" : p.erros}</span>
                        {sem ? <Link className="font-mono text-[11px] text-accent hover:underline" href="/configuracoes">Cadastrar chave</Link>
                          : <span className="font-mono text-[11px] text-muted" title="Só aparece quando o provedor expõe o dado. Nunca é estimado.">—</span>}
                      </div>
                    );
                  })}
                </div>
              </div>
              <p className="mt-2 text-[11px] leading-snug text-faint">&quot;eq.&quot; = custo equivalente de uma assinatura (o que custaria na API). Saldo, cota e limite só aparecem quando o provedor expõe o dado; hoje nenhum provedor é consultado, por isso &quot;—&quot;.</p>
            </Painel>
            {admin && <CartaoClaudeCode />}
          </div>
          <MediaDiaria provedor={provedor} admin={admin} />
          <div className="grid gap-3 lg:grid-cols-[1.75fr_1fr]">
            <Painel titulo="Tokens por hora · por provedor" direita={
              <div className="flex flex-wrap gap-3.5 font-mono text-[11px] leading-none text-faint">{nomes.filter((n) => c.horas.some((h) => h.tokensPorProvedor[n])).map((n) => (
                <span key={n} className="inline-flex items-center gap-1.5"><i className="h-2 w-2 rounded-sm" style={{ background: TONS[nomes.indexOf(n) % TONS.length] }} />{nomeProv(n)}</span>
              ))}</div>}>
              <Empilhado horas={c.horas} provedores={nomes} />
            </Painel>
            <Painel titulo="Consumo por origem">
              {c.origens.length === 0 ? <div className="mt-3"><Empty>Sem dados neste período.</Empty></div> : (
                <div className="mt-4 flex flex-1 flex-col justify-center gap-3">
                  {c.origens.map((o) => (
                    <div key={o.origem} className="grid grid-cols-[110px_1fr_auto] items-center gap-2.5 text-[12.5px] text-muted" title={`${o.chamadas} chamadas`}>
                      <span className="truncate">{ORIGEM_NOME[o.origem] ?? o.origem}</span>
                      <i className="relative block h-2 rounded bg-line"><u className="absolute inset-y-0 left-0 rounded no-underline" style={{ width: `${(o.tokens / maiorOrigem) * 100}%`, background: "var(--color-accent)" }} /></i>
                      <b className="text-right font-mono text-[11px] font-medium text-ink">{tok(o.tokens)}</b>
                    </div>
                  ))}
                </div>
              )}
            </Painel>
          </div>
        </>
      )}
    </div>
  );
}

// ---------- ajustes (admin) ----------
const PARAMS: { k: string; l: string; d: string }[] = [
  { k: "sigmas", l: "Desvios para anomalia", d: "Fora de média ± N desvios (padrão 3)" },
  { k: "minutos", l: "Minutos seguidos fora", d: "Tempo mínimo antes de abrir a anomalia (padrão 3)" },
  { k: "dias_minimos", l: "Dias de histórico", d: "Antes disso, só limites fixos (padrão 7)" },
  { k: "semanas", l: "Semanas na faixa normal", d: "Janela usada para média e desvio (padrão 4)" },
  { k: "amostras_minimas", l: "Ocorrências mínimas na faixa", d: "Dias comparáveis (mesmo dia da semana e hora) antes de usar a faixa (padrão 3)" },
  { k: "intervalo_aviso_min", l: "Intervalo entre avisos (min)", d: "Para não repetir o aviso da mesma anomalia (padrão 30)" },
  { k: "fechamento_minutos", l: "Minutos normais para fechar", d: "A anomalia fecha sozinha (padrão 5)" },
  { k: "resumo_avisos_horas", l: "Resumo de avisos: a cada (horas)", d: "Padrão 6; 0 = avisos só na tela" },
  { k: "estado_minutos", l: "Estado em erro: minutos seguidos", d: "WhatsApp desconectado, API ou banco em erro (padrão 3)" },
  { k: "parada_minutos", l: "Parada: minutos em zero", d: "Com base estatística (padrão 3)" },
  { k: "parada_quase_zero", l: "Parada: quase zero (por minuto)", d: "Até este valor conta como zero (padrão 0)" },
  { k: "parada_min_requisicoes", l: "Parada: mínimo esperado de requisições/min", d: "Padrão 0 = desligada; ex.: 5" },
  { k: "parada_min_consultas", l: "Parada: mínimo esperado de consultas/min", d: "Padrão 0 = desligada; ex.: 5" },
  { k: "parada_min_whatsapp", l: "Parada: mínimo esperado de mensagens/min", d: "WhatsApp recebidas; padrão 0 = desligada (a conexão já é verificada)" },
  { k: "parada_base_fraca_minutos", l: "Parada com base fraca: minutos em zero", d: "Só em horário comercial (padrão 10)" },
  { k: "comercial_inicio", l: "Horário comercial: início", d: "Hora de 0 a 23, dias úteis (padrão 8)" },
  { k: "comercial_fim", l: "Horário comercial: fim", d: "Hora de 1 a 24 (padrão 18)" },
  { k: "ret_bruto_dias", l: "Retenção: bruto (dias)", d: "Padrão 7" },
  { k: "ret_min_dias", l: "Retenção: por minuto (dias)", d: "Padrão 30" },
  { k: "ret_hora_dias", l: "Retenção: por hora (dias)", d: "Padrão 180 (máximo 180, mínimo 60)" },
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
      <CartaoLimpeza />
    </div>
  );
}

// ---------- tela ----------
type Aba = "fluxo" | "consumo" | "anomalias" | "ajustes";

export function MetricasView() {
  const me = useMe();
  const admin = me?.admin ?? false;
  const reduzido = usePrefersReducedMotion();
  const [aba, setAba] = useState<Aba>("consumo");
  const [fluxo, setFluxo] = useState<Fluxo | null>(null);
  const [erro, setErro] = useState<string | null>(null);
  const [aberto, setAberto] = useState<string | null>(null);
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
  // Atualiza a cada 5 s só enquanto a janela está visível
  useEffect(() => {
    if (!admin) return;
    carregarFluxo();
    const t = setInterval(() => { if (!document.hidden) carregarFluxo(); }, 5000);
    return () => clearInterval(t);
  }, [admin, carregarFluxo]);

  const nos = useMemo(() => Object.fromEntries((fluxo?.nos ?? []).map((n) => [n.id, n])) as Record<string, No>, [fluxo]);
  const abas = (admin
    ? [["fluxo", "Fluxo ao vivo"], ["consumo", "Consumo de IA"], ["anomalias", "Anomalias"], ["ajustes", "Ajustes"]]
    : [["consumo", "Consumo de IA"]]) as readonly (readonly [Aba, string])[];
  useShareContext("Métricas", fluxo ? `Anomalias abertas: ${fluxo.criticas} críticas, ${fluxo.avisos} avisos. ${fluxo.nos.map((n) => `${n.rotulo}: ${ESTADO_TXT[n.estado]}`).join("; ")}` : "");

  if (admin && aberto) {
    return <DetalheNo id={aberto} nome={nos[aberto]?.rotulo ?? aberto} nos={nos} onBack={() => setAberto(null)} onChanged={carregarFluxo} />;
  }

  return (
    <div>
      <div className="mb-4 flex flex-wrap items-center gap-3">
        <h1 className="font-display text-xl font-semibold leading-none tracking-tight">Métricas</h1>
        {abas.length > 1 && <Seg aba rotulo="Seções das métricas" valor={aba} onChange={(a) => { escolhida.current = true; setAba(a); }} opcoes={abas} />}
        <span className="flex-1" />
        {admin && aba === "fluxo" && (
          <span className="inline-flex items-center gap-2 rounded-full bg-accent-soft px-2.5 py-1.5 text-[11px] font-semibold uppercase leading-none tracking-[0.06em] text-accent">
            <i className="metricas-live-dot h-[7px] w-[7px] rounded-full bg-accent" />Ao vivo · atualiza a cada 5 s{reduzido ? " · animação desligada" : ""}
          </span>
        )}
      </div>
      {admin && fluxo && fluxo.anomaliasAbertas > 0 && (
        <button onClick={() => { escolhida.current = true; setAba("anomalias"); }} className="mb-3 flex w-full items-center gap-2.5 rounded-xl border px-3 py-3 text-left"
          style={{ background: "color-mix(in srgb, var(--color-warn) 14%, var(--color-panel))", borderColor: "color-mix(in srgb, var(--color-warn) 40%, transparent)" }}>
          <span style={{ color: "var(--color-warn)" }}><Icon name="alert" className="h-5 w-5" /></span>
          <span className="flex-1">
            <span className="block text-[13px] font-semibold leading-snug" style={{ color: fluxo.criticas ? "var(--color-danger)" : "var(--color-warn)" }}>Anomalias abertas: {contagem(fluxo.criticas, fluxo.avisos)}</span>
            <span className="block text-[12.5px] leading-snug text-muted">Toque para ver.</span>
          </span>
          <span className="font-mono text-[11px]" style={{ color: "var(--color-warn)" }}>ver</span>
        </button>
      )}
      {aba === "fluxo" && admin && <AbaFluxo fluxo={fluxo} nos={nos} erro={erro} onOpen={setAberto} />}
      {aba === "consumo" && <AbaConsumo admin={admin} />}
      {aba === "anomalias" && admin && <AbaAnomalias fluxo={fluxo} nos={nos} onChanged={carregarFluxo} />}
      {aba === "ajustes" && admin && <AbaAjustes />}
    </div>
  );
}
