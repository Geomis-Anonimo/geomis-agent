"use client";

import { useCallback, useEffect, useState } from "react";
import { api, fmt, type ChatDiagEntry, type ChatDiagStatus } from "@/lib/api";
import { loadMe, useMe } from "@/lib/me";
import { Badge, Button, Card, Empty, Field, Notice, inputCls, useAction } from "@/components/ui";

type Credencial = { provedor: "anthropic" | "openai" | "gemini" | "deepseek" | "compat"; hint: string | null; baseUrl: string | null; modelo: string | null; atualizadoEm: string;
  status: "nao_testado" | "conectado" | "erro_autenticacao" | "erro"; statusMsg: string | null; testadoEm: string | null };

/** Status do "Testar conexão" na lista de chaves. */
const STATUS: Record<Credencial["status"], { label: string; tone: "ok" | "warn" | "danger" | "neutral" }> = {
  conectado: { label: "Conectado", tone: "ok" },
  erro_autenticacao: { label: "Erro de autenticação", tone: "danger" },
  erro: { label: "Com erro", tone: "danger" },
  nao_testado: { label: "Não testado", tone: "neutral" },
};

const PROVEDORES: { id: Credencial["provedor"]; label: string; desc: string }[] = [
  { id: "anthropic", label: "Anthropic (Claude)", desc: "Chave de API do console da Anthropic (sk-ant-…). Libera sonnet, opus, fable e haiku." },
  { id: "openai", label: "OpenAI", desc: "Chave de API da OpenAI (sk-…). Libera os modelos GPT (escolha no seletor do chat, em Configurações → Modelo, ou com /definir-modelo)." },
  { id: "gemini", label: "Google (Gemini)", desc: "Chave de API do Google AI Studio. Libera os modelos Gemini (com esforço Baixo, Médio e Alto e leitura de imagem)." },
  { id: "deepseek", label: "DeepSeek", desc: "Chave de API da plataforma DeepSeek. Libera deepseek-chat e deepseek-reasoner (este já raciocina; não lê imagem)." },
  { id: "compat", label: "Compatível (OpenRouter e afins)", desc: "Qualquer API compatível com a da OpenAI: endereço https, chave e o modelo do provedor." },
];

/** Configurações → Seu nome: aparece nas conversas compartilhadas (REGRAS.md 19). */
export function MeuNome() {
  const me = useMe();
  const [nome, setNome] = useState("");
  const { busy, msg, setMsg, run } = useAction();
  useEffect(() => { if (me) setNome(me.nome); }, [me]);
  return (
    <Card title="Seu nome">
      <Notice msg={msg} onClose={() => setMsg(null)} />
      <form className="flex flex-wrap items-end gap-2" onSubmit={(e) => {
        e.preventDefault();
        run(async () => { await api("me/nome", { method: "PUT", body: JSON.stringify({ nome }) }); await loadMe(true); }, "Nome salvo.");
      }}>
        <Field label={me ? `Como você aparece para os outros (${me.email}${me.admin ? " · admin" : ""})` : "Nome"} className="min-w-56 flex-1">
          <input maxLength={120} value={nome} onChange={(e) => setNome(e.target.value)} className={inputCls} />
        </Field>
        <Button type="submit" disabled={busy || !nome.trim()}>Salvar</Button>
      </form>
    </Card>
  );
}

/**
 * Configurações → Chaves de IA (REGRAS.md 19.3). Cada usuário usa a própria chave; ela fica criptografada no
 * banco e nunca volta para a tela (só os 4 últimos caracteres).
 */
export function ChavesIA({ onChange }: { onChange?: () => void }) {
  const me = useMe();
  const [lista, setLista] = useState<Credencial[]>([]);
  const [editando, setEditando] = useState<Credencial["provedor"] | null>(null);
  const [form, setForm] = useState({ apiKey: "", baseUrl: "https://openrouter.ai/api/v1", modelo: "" });
  const { busy, msg, setMsg, run } = useAction();
  const [testando, setTestando] = useState<string | null>(null);

  const load = useCallback(async () => setLista(await api<Credencial[]>("agent/credentials")), []);
  useEffect(() => { load().catch((e: Error) => setMsg({ kind: "err", text: e.message })); }, [load, setMsg]);

  function abrir(p: Credencial["provedor"]) {
    const atual = lista.find((c) => c.provedor === p);
    setForm({ apiKey: "", baseUrl: atual?.baseUrl ?? "https://openrouter.ai/api/v1", modelo: atual?.modelo ?? "" });
    setEditando(p);
  }

  async function testar(p: Credencial["provedor"]) {
    setTestando(p);
    try {
      const c = await api<Credencial>(`agent/credentials/${p}/test`, { method: "POST" });
      setMsg(c.status === "conectado" ? { kind: "ok", text: "Conectado." } : { kind: "err", text: c.statusMsg ?? "Não consegui conectar." });
      await load();
    } catch (e) {
      setMsg({ kind: "err", text: (e as Error).message });
    } finally {
      setTestando(null);
    }
  }

  return (
    <Card title="Chaves de IA">
      <div className="space-y-3">
        <Notice msg={msg} onClose={() => setMsg(null)} />
        <p className="text-xs text-muted">
          {me?.admin
            ? "Sem chave própria, o seu chat usa a configuração do servidor. Com chave, usa a sua."
            : "O chat usa a sua chave. Sem nenhuma, ele pede para cadastrar (a não ser que o admin tenha liberado a dele por um prazo)."}
        </p>
        <ul className="divide-y divide-line">
          {PROVEDORES.map((p) => {
            const c = lista.find((x) => x.provedor === p.id);
            return (
              <li key={p.id} className="py-3">
                <div className="flex flex-wrap items-center gap-2">
                  <p className="flex-1 text-sm font-medium">{p.label} {c && <Badge tone="neutral">{c.hint}</Badge>} {c && <Badge tone={STATUS[c.status].tone}>{STATUS[c.status].label}</Badge>}</p>
                  {c && <Button size="sm" variant="outline" disabled={busy || testando !== null} onClick={() => testar(p.id)}>{testando === p.id ? "Testando…" : "Testar conexão"}</Button>}
                  <Button size="sm" variant="outline" onClick={() => abrir(p.id)}>{c ? "Trocar" : "Cadastrar"}</Button>
                  {c && <Button size="sm" variant="danger" disabled={busy}
                    onClick={() => run(async () => { await api(`agent/credentials/${p.id}`, { method: "DELETE" }); await load(); onChange?.(); }, "Chave removida.")}>Remover</Button>}
                </div>
                <p className="mt-0.5 text-xs text-faint">{p.desc}{c?.modelo ? ` Modelo: ${c.modelo}.` : ""}{c ? ` Atualizada em ${fmt(c.atualizadoEm)}.` : ""}</p>
                {c && c.status !== "conectado" && c.status !== "nao_testado" && c.statusMsg && <p className="mt-0.5 text-xs text-danger">{c.statusMsg}</p>}
                {editando === p.id && (
                  <form className="mt-3 grid gap-2 rounded-lg border border-line p-3" onSubmit={(e) => {
                    e.preventDefault();
                    run(async () => {
                      const c = await api<Credencial>(`agent/credentials/${p.id}`, { method: "PUT", body: JSON.stringify(p.id === "compat" ? form : { apiKey: form.apiKey }) });
                      setEditando(null);
                      await load();
                      onChange?.();
                      // A chave fica salva mesmo se o teste falhar; o motivo aparece aqui e na lista
                      if (c.status !== "conectado") throw new Error(`Chave salva, mas o teste de conexão falhou: ${c.statusMsg ?? "sem detalhe"}`);
                    }, "Chave salva (criptografada). Conectado.");
                  }}>
                    <Field label="Chave de API">
                      <input type="password" required minLength={20} maxLength={400} autoComplete="off" value={form.apiKey}
                        onChange={(e) => setForm({ ...form, apiKey: e.target.value })} className={`${inputCls} text-xs`} />
                    </Field>
                    {p.id === "compat" && (
                      <>
                        <Field label="Endereço da API (https)" hint="OpenRouter: https://openrouter.ai/api/v1">
                          <input type="url" required maxLength={300} value={form.baseUrl} onChange={(e) => setForm({ ...form, baseUrl: e.target.value })} className={`${inputCls} text-xs`} />
                        </Field>
                        <Field label="Modelo" hint="Id do modelo no provedor, ex.: openai/gpt-4o-mini">
                          <input required maxLength={120} value={form.modelo} onChange={(e) => setForm({ ...form, modelo: e.target.value })} className={`${inputCls} text-xs`} />
                        </Field>
                      </>
                    )}
                    <div className="flex justify-end gap-2">
                      <Button type="button" size="sm" variant="ghost" onClick={() => setEditando(null)}>Cancelar</Button>
                      <Button type="submit" size="sm" disabled={busy}>Salvar</Button>
                    </div>
                  </form>
                )}
              </li>
            );
          })}
        </ul>
      </div>
    </Card>
  );
}

const PROV_LABEL: Record<string, string> = { claude: "Anthropic (Claude)", openai: "OpenAI", gemini: "Google (Gemini)", deepseek: "DeepSeek", compat: "Compatível" };

/** Uma linha por mensagem, em texto puro: é o que o botão "Copiar" leva para colar no chat. */
function diagTexto(e: ChatDiagEntry): string {
  const ev = Object.entries(e.events).map(([k, v]) => `${k}=${v}`).join(", ") || "—";
  return [
    `${fmt(e.at)} | ${PROV_LABEL[e.provider] ?? e.provider} | modelo ${e.model ?? "—"} | ${e.outcome}`,
    `endpoint: ${e.endpoint ?? "—"} | stream: ${e.stream ? "sim" : "não"} | rodadas: ${e.rounds}`,
    `ferramentas: ${e.toolsSent} enviadas de ${e.toolsOffered} | prompt: ${e.promptChars} caracteres | HTTP: ${e.status ?? "—"}`,
    `eventos: ${ev} | finish_reason: ${e.finishReason ?? "—"}`,
    `chamadas de ferramenta: ${e.toolCalls.join(", ") || "—"}`,
    ...(e.error ? [`erro: ${e.error}`] : []),
  ].join("\n");
}

/**
 * Configurações → Diagnóstico do chat (REGRAS.md 11.4). Liga por 1 h (desliga sozinho); cada mensagem gera um registro
 * sem chave, sem segredos e sem o conteúdo das mensagens. Os registros somem em 24 h ou quando o dono apaga.
 */
export function DiagnosticoChat() {
  const [st, setSt] = useState<ChatDiagStatus | null>(null);
  const [entries, setEntries] = useState<ChatDiagEntry[]>([]);
  const [provider, setProvider] = useState("");
  const { busy, msg, setMsg, run } = useAction();

  const load = useCallback(async () => {
    setSt(await api<ChatDiagStatus>("agent/diagnostic"));
    setEntries(await api<ChatDiagEntry[]>(`agent/diagnostic/entries${provider ? `?provider=${encodeURIComponent(provider)}` : ""}`));
  }, [provider]);
  useEffect(() => { load().catch((e: Error) => setMsg({ kind: "err", text: e.message })); }, [load, setMsg]);

  async function copiar() {
    try {
      await navigator.clipboard.writeText(entries.map(diagTexto).join("\n\n"));
      setMsg({ kind: "ok", text: "Diagnóstico copiado." });
    } catch {
      setMsg({ kind: "err", text: "Não consegui copiar. Selecione o texto e copie." });
    }
  }

  return (
    <Card title="Diagnóstico do chat">
      <div className="space-y-3">
        <Notice msg={msg} onClose={() => setMsg(null)} />
        <p className="text-xs text-muted">
          Registra, a cada mensagem do chat, o provedor, o modelo, o endereço (sem a chave), quantas ferramentas foram enviadas, o tamanho do prompt,
          o status HTTP, os eventos do stream, o motivo de término e o erro resumido. Nunca guarda a chave, os segredos nem o texto das mensagens.
          Fica ligado por 1 h e desliga sozinho; os registros somem em 24 h.
        </p>
        <div className="flex flex-wrap items-center gap-2 text-sm">
          {st?.active ? <Badge tone="warn">ligado até {fmt(st.expiresAt ?? "")}</Badge> : <Badge tone="neutral">desligado</Badge>}
          <Button size="sm" variant="outline" disabled={busy}
            onClick={() => run(async () => { setSt(await api<ChatDiagStatus>("agent/diagnostic", { method: "POST" })); await load(); }, "Diagnóstico ligado por 1 h.")}>
            {st?.active ? "Religar por 1 h" : "Ligar por 1 h"}
          </Button>
          {st?.active && <Button size="sm" variant="ghost" disabled={busy}
            onClick={() => run(async () => { await api("agent/diagnostic/enabled", { method: "DELETE" }); await load(); }, "Diagnóstico desligado.")}>Desligar</Button>}
          <select value={provider} onChange={(e) => setProvider(e.target.value)} className={`${inputCls} !w-auto text-xs`} aria-label="Filtrar por provedor">
            <option value="">Todos os provedores</option>
            {Object.entries(PROV_LABEL).map(([id, label]) => <option key={id} value={id}>{label}</option>)}
          </select>
          <Button size="sm" variant="outline" disabled={busy || entries.length === 0} onClick={copiar}>Copiar</Button>
          <Button size="sm" variant="danger" disabled={busy || (st?.count ?? 0) === 0}
            onClick={() => confirm("Apagar todos os registros do diagnóstico do chat?") && run(async () => { await api("agent/diagnostic/entries", { method: "DELETE" }); await load(); }, "Registros apagados.")}>Apagar registros</Button>
        </div>
        {entries.length === 0 ? <Empty>Nenhum registro{st?.active ? " ainda. Mande uma mensagem no chat." : "."}</Empty> : (
          <ol className="space-y-2">
            {entries.map((e, i) => (
              <li key={`${e.at}-${i}`} className="rounded-lg border border-line p-2 text-xs">
                <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
                  <span className="text-faint">{fmt(e.at)}</span>
                  <span className="font-medium">{PROV_LABEL[e.provider] ?? e.provider}</span>
                  <span className="font-mono">{e.model ?? "—"}</span>
                  <Badge tone={e.outcome === "ok" ? "ok" : "danger"}>{e.outcome}</Badge>
                  {e.status != null && <span>HTTP {e.status}</span>}
                </div>
                <pre className="mt-1 whitespace-pre-wrap break-all font-mono text-faint">{diagTexto(e).split("\n").slice(1).join("\n")}</pre>
              </li>
            ))}
          </ol>
        )}
      </div>
    </Card>
  );
}
