"use client";

import { useCallback, useEffect, useState } from "react";
import { api, fmt } from "@/lib/api";
import { Badge, Button, Card, Field, Notice, Toggle, inputCls, useAction } from "@/components/ui";

type Regra = { tabela: string; grupo: "LOG" | "METRICA"; rotulo: string; chaveDias: string | null; padrao: number; permiteNunca: boolean };
type Item = { item: string; linhas: number; duracaoMs: number; erro: string | null };
type Rodada = { id: number; origem: string; simulado: boolean; inicio: string; fim: string | null; itens: Item[] };
type Estado = { config: Record<string, string>; regras: Regra[]; rodando: boolean; execucoes: Rodada[] };
type Linha = { tabela: string; classe: string; colunaData: string; retencao: string; semLimite: boolean; linhas: number; bytes: number };

const tamanho = (b: number) => (b >= 1048576 ? `${(b / 1048576).toFixed(1).replace(".", ",")} MB` : `${Math.ceil(b / 1024)} KB`);

/** Cartão "Limpeza" (REGRAS.md 25): retenção, simulação, últimas execuções e inventário das tabelas. Só o admin. */
export function CartaoLimpeza() {
  const [estado, setEstado] = useState<Estado | null>(null);
  const [cfg, setCfg] = useState<Record<string, string>>({});
  const [tabelas, setTabelas] = useState<Linha[] | null>(null);
  const { busy, msg, setMsg, run } = useAction();

  const aplicar = useCallback((e: Estado) => { setEstado(e); setCfg(e.config); }, []);
  useEffect(() => { api<Estado>("metricas/limpeza").then(aplicar).catch((e: Error) => setMsg({ kind: "err", text: e.message })); }, [aplicar, setMsg]);

  if (!estado) return <Card title="Limpeza do banco"><Notice msg={msg} onClose={() => setMsg(null)} /><p className="text-sm text-faint">Carregando…</p></Card>;

  const simulando = estado.config.dry_run !== "false";
  const rotulo = (item: string) => estado.regras.find((r) => r.tabela === item)?.rotulo ?? item;
  const salvar = (novos: Record<string, string>, ok: string) =>
    run(async () => aplicar(await api<Estado>("metricas/limpeza", { method: "PUT", body: JSON.stringify(novos) })), ok);
  const rodar = (rota: "simular" | "executar", ok: string) =>
    run(async () => {
      await api<Rodada>(`metricas/limpeza/${rota}`, { method: "POST" });
      aplicar(await api<Estado>("metricas/limpeza"));
    }, ok);
  const campo = (k: string, l: string, d: string) => (
    <Field key={k} label={l} hint={d}>
      <input className={inputCls} inputMode="numeric" value={cfg[k] ?? ""} onChange={(e) => setCfg({ ...cfg, [k]: e.target.value })} />
    </Field>
  );

  return (
    <Card title="Limpeza do banco">
      <Notice msg={msg} onClose={() => setMsg(null)} />
      <div className="flex flex-wrap items-center gap-3">
        <Badge tone={simulando ? "ok" : "warn"}>{simulando ? "Simulação: nada é apagado" : "Exclusão real ligada"}</Badge>
        <span className="inline-flex items-center gap-2 text-sm">
          <Toggle checked={!simulando} disabled={busy} label="Apagar de verdade" onChange={(v) => {
            if (v && !window.confirm("Ligar a exclusão real? As linhas apagadas não voltam. Rode \"Simular agora\" e confira as contagens antes.")) return;
            salvar({ dry_run: v ? "false" : "true" }, v ? "Exclusão real ligada." : "Voltou para simulação.");
          }} />
          Apagar de verdade
        </span>
        <span className="flex-1" />
        <Button size="sm" variant="outline" disabled={busy || estado.rodando} onClick={() => rodar("simular", "Simulação pronta.")}>Simular agora</Button>
        {!simulando && (
          <Button size="sm" variant="danger" disabled={busy || estado.rodando} onClick={() => {
            if (window.confirm("Apagar agora o que passou da retenção? Não tem como desfazer.")) rodar("executar", "Limpeza executada.");
          }}>Apagar agora</Button>
        )}
      </div>
      <p className="mt-2 text-xs text-muted">Roda uma vez por dia no horário abaixo (America/Sao_Paulo). Documentos, tarefas, lembretes, sites, regras, MCPs, clusters, configurações e usuários nunca são apagados. Backups antigos guardam os dados até a rotação deles.</p>

      <div className="mt-3 grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
        <Field label="Horário" hint="Padrão 03:30">
          <input type="time" className={inputCls} value={cfg.hora ?? ""} onChange={(e) => setCfg({ ...cfg, hora: e.target.value })} />
        </Field>
        {estado.regras.filter((r) => r.chaveDias).map((r) =>
          campo(r.chaveDias!, `${r.rotulo} (dias)`,
            `Padrão ${r.padrao}${r.grupo === "METRICA" ? " (máximo)" : ""}${r.permiteNunca ? " · 0 = nunca apagar" : ""}`))}
        {campo("arquivadas_dias", "Conversas arquivadas (dias)", "0 = nunca apagar (padrão)")}
        {campo("ativas_dias", "Conversas ativas (dias sem mensagem)", "0 = nunca apagar (padrão)")}
      </div>
      <p className="mt-2 text-xs text-faint">O consumo de IA e a infraestrutura por hora seguem &quot;Retenção: por hora (dias)&quot; em Parâmetros (máximo 180).</p>
      <div className="mt-3">
        <Button disabled={busy} onClick={() => {
          const { dry_run: _d, ...resto } = cfg;
          const idade = (k: string) => Number(resto[k]) > 0 && resto[k] !== estado.config[k];
          if ((idade("arquivadas_dias") || idade("ativas_dias")) && !window.confirm("Conversas mais velhas que o prazo serão excluídas de vez. Continuar?")) return;
          salvar(resto, "Ajustes da limpeza salvos.");
        }}>Salvar ajustes</Button>
      </div>

      <h3 className="mt-5 text-sm font-medium">Últimas execuções</h3>
      {estado.execucoes.length === 0 && <p className="mt-1 text-xs text-faint">Nenhuma ainda.</p>}
      <div className="mt-1 space-y-1">
        {estado.execucoes.map((x, i) => (
          <details key={x.id} open={i === 0} className="rounded-lg border border-line px-3 py-2 text-xs">
            <summary className="cursor-pointer">
              {fmt(x.inicio)} · {x.origem} · {x.simulado ? "simulação" : "exclusão"} · {x.itens.reduce((s, t) => s + t.linhas, 0)} linhas
              {x.itens.some((t) => t.erro) && <span className="ml-1 text-danger">· com falha</span>}
              {!x.fim && <span className="ml-1 text-warn">· incompleta</span>}
            </summary>
            <table className="mt-2 w-full text-left">
              <thead className="text-faint"><tr><th>O quê</th><th className="text-right">{x.simulado ? "Sairiam" : "Apagadas"}</th><th className="text-right">Duração</th><th>Erro</th></tr></thead>
              <tbody>{x.itens.map((t) => (
                <tr key={t.item} className="border-t border-line">
                  <td className="py-1">{rotulo(t.item)}</td><td className="text-right font-mono">{t.linhas}</td>
                  <td className="text-right font-mono">{t.duracaoMs} ms</td><td className="text-danger">{t.erro ?? ""}</td>
                </tr>))}</tbody>
            </table>
          </details>
        ))}
      </div>

      <div className="mt-5">
        <Button size="sm" variant="outline" disabled={busy}
          onClick={() => (tabelas ? setTabelas(null) : run(async () => setTabelas(await api<Linha[]>("metricas/limpeza/inventario"))))}>
          {tabelas ? "Esconder inventário" : "Ver inventário das tabelas"}
        </Button>
      </div>
      {tabelas && (
        <div className="mt-2 overflow-x-auto">
          <table className="w-full text-left text-xs">
            <thead className="text-faint"><tr><th>Tabela</th><th>Classe</th><th className="text-right">Linhas</th><th className="text-right">Tamanho</th><th className="pl-3">Data usada</th><th>Retenção</th></tr></thead>
            <tbody>{tabelas.map((t) => (
              <tr key={t.tabela} className="border-t border-line align-top">
                <td className="py-1 font-mono">{t.tabela}</td><td>{t.classe}</td><td className="text-right font-mono">{t.linhas}</td>
                <td className="whitespace-nowrap text-right font-mono">{tamanho(t.bytes)}</td><td className="pl-3">{t.colunaData}</td>
                <td>{t.retencao}{t.semLimite && <span className="ml-1 text-warn">(cresce sem limite)</span>}</td>
              </tr>))}</tbody>
          </table>
        </div>
      )}
    </Card>
  );
}
