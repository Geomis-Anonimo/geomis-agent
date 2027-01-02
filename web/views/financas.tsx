"use client";

import { usePathname } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import { Button, Notice, useAction } from "@/components/ui";
import { api } from "@/lib/api";
import { PaneHeader } from "./financas/componentes";
import { ConfiguracaoView } from "./financas/configuracao";
import { ExtratoView } from "./financas/extrato";
import { FaturasView } from "./financas/faturas";
import { InvestimentosView } from "./financas/investimentos";
import { LancamentoModal } from "./financas/lancamento";
import { dataHora, mesAno, type Visao } from "./financas/tipos";
import { VisaoGeral } from "./financas/visao";

const ABAS = [
  { id: "", label: "Visão geral", titulo: "Finanças", icone: "carteira" },
  { id: "extrato", label: "Extrato", titulo: "Finanças · Extrato", icone: "docs" },
  { id: "faturas", label: "Faturas", titulo: "Finanças · Faturas", icone: "carteira" },
  { id: "investimentos", label: "Investimentos", titulo: "Finanças · Investimentos", icone: "metricas" },
  { id: "configuracao", label: "Configuração", titulo: "Finanças · Configuração", icone: "mcps" },
] as const;

/**
 * Módulo Finanças (REGRAS.md 26). Não publica nada para o contexto do chat: dados bancários não vão para a IA.
 * Na rota /financas a aba fica no endereço; num painel da Mesa, só no estado.
 */
export function FinancasView() {
  const path = usePathname();
  const naRota = path.startsWith("/financas");
  const [local, setLocal] = useState("");
  const aba = ABAS.find((a) => a.id === (naRota ? (path.split("/")[2] ?? "") : local)) ?? ABAS[0];
  const ir = (id: string) => (naRota ? window.history.pushState(null, "", id ? `/financas/${id}` : "/financas") : setLocal(id));

  const [visao, setVisao] = useState<Visao | null>(null);
  const [versao, setVersao] = useState(0);
  const [novo, setNovo] = useState(false);
  const { busy, msg, setMsg, run } = useAction();

  const carregar = useCallback(async () => {
    try {
      setVisao(await api<Visao>("financas/visao"));
    } catch (e) {
      setMsg({ kind: "err", text: (e as Error).message });
    }
  }, [setMsg]);
  useEffect(() => { carregar(); }, [carregar, aba.id]);

  // enquanto sincroniza, relê; ao terminar, as outras abas recarregam
  useEffect(() => {
    if (!visao?.sincronizando) return;
    const t = setTimeout(async () => {
      try {
        const v = await api<Visao>("financas/visao");
        setVisao(v);
        if (!v.sincronizando) setVersao((n) => n + 1);
      } catch {
        setVisao((v) => (v ? { ...v } : v));
      }
    }, 3000);
    return () => clearTimeout(t);
  }, [visao]);

  async function atualizar() {
    const ok = await run(async () => { await api("financas/sincronizar", { method: "POST" }); return true; });
    if (ok) await carregar();
  }

  return (
    <div className="@container flex h-full min-h-0 flex-col overflow-hidden rounded-[10px] border border-line bg-panel">
      <PaneHeader icon={aba.icone} title={aba.titulo} path={aba.id ? `/financas/${aba.id}` : "/financas"} />
      {aba.id === "" && (
        <div className="flex flex-wrap items-center gap-2.5 px-4 pt-4 @3xl:px-5">
          <span className="font-display text-2xl font-semibold">{visao ? mesAno(visao.hoje) : "Finanças"}</span>
          {visao && <span className="font-mono text-[11px] text-faint">{visao.sincronizando ? "sincronizando…" : `última sincronização ${visao.ultimaSync ? dataHora(visao.ultimaSync) : "—"}`}</span>}
          <div className="ml-auto flex gap-2">
            <Button size="sm" variant="outline" onClick={() => setNovo(true)}>+ Lançamento manual</Button>
            <Button size="sm" disabled={busy || visao?.sincronizando || !visao?.configurado} onClick={atualizar}>Sincronizar agora</Button>
          </div>
        </div>
      )}
      <nav className="flex shrink-0 flex-wrap gap-1.5 px-4 py-2.5 @3xl:px-5" aria-label="Abas de Finanças">
        {ABAS.map((a) => (
          <button key={a.id} onClick={() => ir(a.id)} aria-current={a.id === aba.id ? "page" : undefined}
            className={`h-6 rounded-full border px-2.5 text-[11px] font-medium ${a.id === aba.id ? "border-transparent bg-accent-soft text-accent" : "border-line bg-raised text-muted hover:text-ink"}`}>
            {a.label}
          </button>
        ))}
      </nav>
      {msg && <div className="px-4 pb-2"><Notice msg={msg} onClose={() => setMsg(null)} /></div>}
      <div className="min-h-0 flex-1">
        {aba.id === "" && <div className="thin-scroll h-full overflow-y-auto">{visao && <VisaoGeral v={visao} onExtrato={() => ir("extrato")} onConfig={() => ir("configuracao")} />}</div>}
        {aba.id === "extrato" && <ExtratoView versao={versao} onMudou={carregar} onNovo={() => setNovo(true)} />}
        {aba.id === "faturas" && <FaturasView versao={versao} />}
        {aba.id === "investimentos" && <InvestimentosView versao={versao} />}
        {aba.id === "configuracao" && <ConfiguracaoView versao={versao} onMudou={carregar} />}
      </div>
      {novo && <LancamentoModal onClose={() => setNovo(false)} onSaved={() => { carregar(); setVersao((n) => n + 1); }} />}
    </div>
  );
}
