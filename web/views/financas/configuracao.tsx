"use client";

import { useCallback, useEffect, useState } from "react";
import { Button, Field, inputCls, Notice, useAction } from "@/components/ui";
import { api } from "@/lib/api";
import { Cartao, Logo, SOFT_WARN } from "./componentes";
import { brl, dataBr, dataHora, lerCentavos, paraCampo, type Config, type Conexao, type Conta } from "./tipos";

type Achada = { nome: string; tipo: string; numero: string | null };

const ESTADO: Record<string, string> = {
  aguardando: "aguardando sincronização", sem_dados: "sem dados", consentimento: "verificar consentimento no Passport", erro: "erro",
};
const json = (method: string, body?: unknown): RequestInit => ({ method, body: body ? JSON.stringify(body) : undefined });
const dia = (instante: string) => dataBr(new Intl.DateTimeFormat("en-CA", { timeZone: "America/Sao_Paulo" }).format(new Date(instante))).slice(0, 5);

export function ConfiguracaoView({ versao, onMudou }: { versao: number; onMudou: () => void }) {
  const [cfg, setCfg] = useState<Config | null>(null);
  const [manuais, setManuais] = useState<Conta[]>([]);
  const { busy, msg, setMsg, run } = useAction();

  const carregar = useCallback(async () => {
    try {
      const [c, e] = await Promise.all([api<Config>("financas/config"), api<{ contas: Conta[] }>("financas/extrato")]);
      setCfg(c);
      setManuais(e.contas.filter((x) => x.tipo === "MANUAL"));
    } catch (e) {
      setMsg({ kind: "err", text: (e as Error).message });
    }
  }, [setMsg]);
  useEffect(() => { carregar(); }, [carregar, versao]);
  const sincronizando = cfg?.conexoes.some((c) => c.sincronizando) ?? false;
  useEffect(() => {
    if (!sincronizando) return;
    const t = setTimeout(() => carregar().then(onMudou), 3000);
    return () => clearTimeout(t);
  }, [cfg, sincronizando, carregar, onMudou]);

  async function fazer(fn: () => Promise<unknown>, ok?: string) {
    const feito = await run(async () => { await fn(); return true; }, ok);
    await carregar();
    if (feito) onMudou();
    return !!feito;
  }

  if (!cfg) return <div className="p-4"><Notice msg={msg} /></div>;
  return (
    <div className="thin-scroll h-full overflow-y-auto">
      <div className="flex flex-wrap items-center gap-2.5 px-4 pt-4">
        <span className="font-display text-2xl font-semibold">Conexão com o Open Finance</span>
        <span className="font-mono text-[11px] text-faint">via Pluggy · acesso pessoal (Meu Pluggy)</span>
      </div>
      <p className="px-4 pb-3.5 pt-1 text-[13px] text-muted">Cada pessoa usa a própria credencial. O Geomis só lê os dados: não faz pagamentos nem Pix.</p>
      <div className="px-4"><Notice msg={msg} onClose={() => setMsg(null)} /></div>
      <div className="grid grid-cols-1 items-start gap-3.5 p-4 @4xl:grid-cols-[1.25fr_1fr]">
        <div className="min-w-0 space-y-3.5">
          <CredencialCartao key={cfg.credencial?.configuradaEm ?? "nova"} cfg={cfg} busy={busy} fazer={fazer} />
          <Cartao titulo="Conexões" extra={<span className="font-mono text-[11px] text-faint">{cfg.conexoes.length} de {cfg.maximo} no plano pessoal</span>}>
            {cfg.conexoes.map((c) => <LinhaConexao key={c.id} c={c} busy={busy} fazer={fazer} />)}
            <p className="px-4 py-3 text-xs leading-relaxed text-muted">
              Primeira carga de cada conexão: <b className="text-ink">últimos 90 dias</b>. Depois, todo dia às 04:00, relendo os últimos 7 dias.
            </p>
          </Cartao>
          <Cartao titulo="Contas manuais">
            {manuais.map((c) => <LinhaManual key={c.id} c={c} busy={busy} fazer={fazer} />)}
            <NovaManual busy={busy} fazer={fazer} />
          </Cartao>
        </div>
        <div className="min-w-0 space-y-3.5">
          {cfg.credencial && cfg.conexoes.length < cfg.maximo && <NovaConexao fazer={fazer} />}
          <Cartao titulo="Como pegar a credencial e o itemId">
            <ol className="list-decimal space-y-2.5 py-4 pl-9 pr-4 text-[12.5px] text-muted">
              <li>Entre em <b className="text-ink">passport.pluggy.ai</b> e conecte seus bancos e cartões.</li>
              <li>Abra <b className="text-ink">Acesso à API</b>, confirme o CPF e escolha as conexões.</li>
              <li>Clique em <b className="text-ink">Criar acesso</b> e cole aqui o Client ID e o Secret. O secret aparece uma vez só (e vence em 180 dias).</li>
              <li>Em <b className="text-ink">Available in the API</b>, copie o itemId de cada banco e adicione aqui.</li>
            </ol>
          </Cartao>
        </div>
      </div>
    </div>
  );
}

type Fazer = (fn: () => Promise<unknown>, ok?: string) => Promise<boolean>;

function CredencialCartao({ cfg, busy, fazer }: { cfg: Config; busy: boolean; fazer: Fazer }) {
  const c = cfg.credencial;
  const [clientId, setClientId] = useState(c?.clientId ?? "");
  const [secret, setSecret] = useState("");
  const [trocar, setTrocar] = useState(!c);
  return (
    <Cartao titulo="Credencial da Pluggy" extra={c?.testadaEm && (
      <span className={`ml-auto font-mono text-[11px] ${c.status === "ok" ? "text-ok" : "text-danger"}`}>
        {c.status === "ok" ? `conexão testada ${dataHora(c.testadaEm)}` : "teste falhou"}
      </span>
    )}>
      <div className="grid grid-cols-1 gap-3.5 px-4 py-4 @xl:grid-cols-2">
        <Field label="Client ID"><input className={`${inputCls} font-mono !text-xs`} autoComplete="off" disabled={!trocar} value={clientId} onChange={(e) => setClientId(e.target.value)} /></Field>
        <Field label="Client Secret" hint={c ? `configurado em ${dia(c.configuradaEm)}` : undefined}>
          <input type="password" autoComplete="new-password" className={`${inputCls} font-mono !text-xs`} disabled={!trocar}
            placeholder={trocar ? "cole o secret" : "guardado criptografado"} value={secret} onChange={(e) => setSecret(e.target.value)} />
        </Field>
      </div>
      {c?.mensagem && <p className="px-4 pb-2 text-xs text-danger">{c.mensagem}</p>}
      <div className="flex flex-wrap items-center gap-2 px-4 pb-4">
        {trocar ? (
          <Button size="sm" disabled={busy || !clientId || !secret}
            onClick={() => fazer(() => api("financas/credencial", json("PUT", { clientId, clientSecret: secret })), "Credencial salva. Clique em Testar conexão.")}>Salvar</Button>
        ) : (
          <>
            <Button size="sm" variant="outline" disabled={busy} onClick={() => fazer(() => api("financas/credencial/testar", json("POST")))}>Testar conexão</Button>
            <Button size="sm" variant="ghost" onClick={() => setTrocar(true)}>Trocar secret</Button>
            <Button size="sm" variant="danger" disabled={busy} onClick={() => {
              if (window.confirm("Apagar a credencial? Isso apaga as conexões e TODOS os dados sincronizados (contas, extrato, faturas e investimentos). Os lançamentos manuais ficam. Não dá para desfazer.")) {
                fazer(() => api("financas/credencial", json("DELETE")), "Credencial e dados sincronizados apagados.");
              }
            }}>Apagar</Button>
          </>
        )}
        <span className="ml-auto text-[11px] text-faint">O secret nunca é mostrado de novo nem vai para o chat.</span>
      </div>
    </Cartao>
  );
}

function LinhaConexao({ c, busy, fazer }: { c: Conexao; busy: boolean; fazer: Fazer }) {
  const [aberta, setAberta] = useState(false);
  const [apelido, setApelido] = useState(c.apelido);
  const [itemId, setItemId] = useState(c.itemId);
  const alerta = c.estado !== "ok" && c.estado !== "aguardando";
  return (
    <div className={`border-b border-line px-4 py-3 ${alerta ? SOFT_WARN : ""}`}>
      <div className="flex flex-wrap items-center gap-3">
        <Logo nome={c.apelido} />
        <div className="min-w-0 flex-1">
          <b className="text-[13px] text-ink">{c.apelido}</b>
          <div className="mt-1 font-mono text-[11px] text-faint">itemId {c.itemId.slice(0, 4)}…{c.itemId.slice(-4)}{c.contas.length ? ` · ${c.contas.join(" + ")}` : ""}</div>
        </div>
        <span className={`font-mono text-[11px] ${alerta ? "text-warn" : "text-ok"}`}>
          {c.sincronizando ? "sincronizando…" : (ESTADO[c.estado] ?? (c.ultimaSync ? `sincronizado ${dataHora(c.ultimaSync)}` : "ok"))}
        </span>
        <Button size="sm" variant={alerta ? "outline" : "ghost"} onClick={() => setAberta(!aberta)}>{alerta ? "Trocar itemId" : "Editar"}</Button>
      </div>
      {c.mensagem && <p className="mt-1.5 text-xs text-warn">{c.mensagem}</p>}
      {aberta && (
        <div className="mt-3 space-y-2.5 rounded-lg border border-line bg-panel p-3">
          <Field label="Apelido"><input className={inputCls} maxLength={40} value={apelido} onChange={(e) => setApelido(e.target.value)} /></Field>
          <Field label="itemId" hint="Reconectou o banco no Passport e o itemId mudou? Cole o novo: o histórico fica.">
            <input className={`${inputCls} font-mono !text-xs`} value={itemId} onChange={(e) => setItemId(e.target.value)} />
          </Field>
          <div className="flex gap-2">
            <Button size="sm" disabled={busy} onClick={async () => { if (await fazer(() => api(`financas/conexoes/${c.id}`, json("PUT", { apelido, itemId })), "Conexão salva.")) setAberta(false); }}>Salvar</Button>
            <Button size="sm" variant="danger" disabled={busy} onClick={() => {
              if (window.confirm(`Apagar a conexão "${c.apelido}"? O histórico dela (contas, extrato, faturas e investimentos) também é apagado.`)) {
                fazer(() => api(`financas/conexoes/${c.id}`, json("DELETE")), "Conexão apagada.");
              }
            }}>Apagar conexão</Button>
          </div>
        </div>
      )}
    </div>
  );
}

function NovaConexao({ fazer }: { fazer: Fazer }) {
  const [apelido, setApelido] = useState("");
  const [itemId, setItemId] = useState("");
  const [achadas, setAchadas] = useState<Achada[] | null>(null);
  const { busy, msg, run } = useAction();
  const limpar = () => { setApelido(""); setItemId(""); setAchadas(null); };
  return (
    <Cartao titulo="Adicionar conexão" className="!border-accent">
      <div className="space-y-3 px-4 py-4">
        <Field label="Apelido"><input className={inputCls} maxLength={40} placeholder="Mercado Pago" value={apelido} onChange={(e) => setApelido(e.target.value)} /></Field>
        <Field label="itemId (copiado do Passport)"><input className={`${inputCls} font-mono !text-xs`} value={itemId} onChange={(e) => { setItemId(e.target.value); setAchadas(null); }} /></Field>
        {achadas && (
          <div className={`space-y-2 rounded-[10px] border border-line p-3 ${achadas.length ? "" : SOFT_WARN}`}>
            <span className="font-mono text-[11px]">{achadas.length ? `itemId válido · ${achadas.length} conta(s) encontrada(s)` : "Nenhuma conta veio. Confira o consentimento no Passport."}</span>
            {achadas.map((a, i) => (
              <div key={i} className="flex items-center gap-2 text-[12.5px]">
                <Logo nome={a.nome} /><b className="min-w-0 truncate">{a.nome}</b>
                <span className="ml-auto font-mono text-[11px] text-faint">{a.tipo}{a.numero ? ` · final ${a.numero}` : ""}</span>
              </div>
            ))}
          </div>
        )}
        <Notice msg={msg} />
        <div className="flex justify-end gap-2">
          <Button size="sm" variant="ghost" onClick={limpar}>Cancelar</Button>
          {!achadas ? (
            <Button size="sm" disabled={busy || !itemId.trim()} onClick={async () => { const r = await run(() => api<Achada[]>("financas/conexoes/validar", json("POST", { itemId }))); if (r) setAchadas(r); }}>Validar</Button>
          ) : (
            <Button size="sm" disabled={busy || !apelido.trim()} onClick={async () => { if (await fazer(() => api("financas/conexoes", json("POST", { itemId, apelido })), "Conexão salva. Carregando os últimos 90 dias…")) limpar(); }}>
              Salvar e carregar 90 dias
            </Button>
          )}
        </div>
      </div>
    </Cartao>
  );
}

function LinhaManual({ c, busy, fazer }: { c: Conta; busy: boolean; fazer: Fazer }) {
  const [nome, setNome] = useState(c.nome);
  const [saldo, setSaldo] = useState(paraCampo(c.saldoInicialCents));
  const cents = lerCentavos(saldo);
  return (
    <div className="flex flex-wrap items-end gap-2 border-b border-line px-4 py-3">
      <Field label="Nome" className="min-w-32 flex-1"><input className={inputCls} maxLength={60} value={nome} onChange={(e) => setNome(e.target.value)} /></Field>
      <Field label="Saldo inicial (R$)" className="w-32"><input className={inputCls} inputMode="decimal" value={saldo} onChange={(e) => setSaldo(e.target.value)} /></Field>
      <span className="pb-2 font-mono text-xs text-muted">saldo {brl(c.saldoCents)}</span>
      <Button size="sm" variant="outline" disabled={busy || cents === null} onClick={() => fazer(() => api(`financas/contas/${c.id}`, json("PUT", { nome, saldoInicialCents: cents })), "Conta salva.")}>Salvar</Button>
      <Button size="sm" variant="danger" disabled={busy} onClick={() => {
        if (window.confirm(`Apagar a conta "${c.nome}" e todos os lançamentos dela?`)) fazer(() => api(`financas/contas/${c.id}`, json("DELETE")), "Conta apagada.");
      }}>Apagar</Button>
    </div>
  );
}

function NovaManual({ busy, fazer }: { busy: boolean; fazer: Fazer }) {
  const [nome, setNome] = useState("");
  const [saldo, setSaldo] = useState("0,00");
  const cents = lerCentavos(saldo);
  return (
    <div className="flex flex-wrap items-end gap-2 px-4 py-3">
      <Field label="Nova conta (ex.: Dinheiro)" className="min-w-32 flex-1"><input className={inputCls} maxLength={60} value={nome} onChange={(e) => setNome(e.target.value)} /></Field>
      <Field label="Saldo inicial (R$)" className="w-32"><input className={inputCls} inputMode="decimal" value={saldo} onChange={(e) => setSaldo(e.target.value)} /></Field>
      <Button size="sm" disabled={busy || !nome.trim() || cents === null}
        onClick={async () => { if (await fazer(() => api("financas/contas", json("POST", { nome, saldoInicialCents: cents })), "Conta criada.")) { setNome(""); setSaldo("0,00"); } }}>Criar</Button>
    </div>
  );
}
