"use client";

import { useCallback, useEffect, useState } from "react";
import { api, fmt } from "@/lib/api";
import { useMe } from "@/lib/me";
import { useShareContext } from "@/lib/workspace";
import { Badge, Button, Card, Empty, Field, Modal, Notice, Toggle, ViewHeader, inputCls, useAction } from "@/components/ui";

type Usuario = {
  id: number;
  email: string;
  nome: string;
  ativo: boolean;
  chaveAdminAte: string | null;
  chaveAdminValida: boolean;
  criadoEm: string;
  temSenha: boolean;
};
type WhatsAppConfig = { ligado: boolean; limite: number; conectados: number };

/** "2026-12-31T18:00" (campo datetime-local) a partir de uma data ISO. */
function toLocalInput(iso: string | null): string {
  if (!iso) return "";
  const d = new Date(iso);
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

/**
 * Módulo Usuários (só o admin, REGRAS.md 19): cadastra quem pode entrar, bloqueia (a sessão cai na hora),
 * remove (com todos os dados) e libera "usar a chave de API do admin" por um prazo.
 */
export function UsuariosView() {
  const me = useMe();
  const [lista, setLista] = useState<Usuario[]>([]);
  const [whats, setWhats] = useState<WhatsAppConfig | null>(null);
  const [novo, setNovo] = useState(false);
  const [chave, setChave] = useState<Usuario | null>(null);
  const [remover, setRemover] = useState<Usuario | null>(null);
  const [senha, setSenha] = useState<Usuario | null>(null);
  const { busy, msg, setMsg, run } = useAction();

  const load = useCallback(async () => {
    const [u, w] = await Promise.all([api<Usuario[]>("usuarios"), api<WhatsAppConfig>("sistema/whatsapp")]);
    setLista(u);
    setWhats(w);
  }, []);

  useEffect(() => {
    if (me?.admin) load().catch((e: Error) => setMsg({ kind: "err", text: e.message }));
  }, [me, load, setMsg]);
  useShareContext("Usuários", lista.length ? `${lista.length} usuários cadastrados (${lista.filter((u) => u.ativo).length} ativos).` : "");

  if (me && !me.admin) return <Empty>Só o admin acessa este módulo.</Empty>;

  async function salvarWhats(ligado: boolean, limite: number) {
    if (!ligado && whats?.ligado && (whats.conectados ?? 0) > 0
      && !window.confirm(`Desligar desconecta e apaga ${whats.conectados} número(s) de usuários. O seu continua. Desligar?`)) return;
    await run(async () => setWhats(await api<WhatsAppConfig>("sistema/whatsapp", { method: "PUT", body: JSON.stringify({ ligado, limite }) })), "Salvo.");
  }

  return (
    <div className="@container space-y-4">
      <ViewHeader title="Usuários" subtitle="Quem pode entrar no Geomis. Cada usuário tem o próprio espaço; você não vê os dados dele."
        actions={<Button onClick={() => setNovo(true)}>Novo usuário</Button>} />
      <Notice msg={msg} onClose={() => setMsg(null)} />

      <Card title="Cadastrados">
        {lista.length === 0 ? <Empty>Nenhum usuário além de você.</Empty> : (
          <ul className="divide-y divide-line">
            {lista.map((u) => (
              <li key={u.id} className="flex flex-wrap items-center gap-3 py-3">
                <div className="min-w-0 flex-1">
                  <p className="truncate text-sm font-medium">{u.nome} {!u.ativo && <Badge tone="danger">bloqueado</Badge>} {!u.temSenha && <Badge tone="warn">sem senha</Badge>}</p>
                  <p className="truncate text-xs text-muted">{u.email} · desde {fmt(u.criadoEm)}</p>
                  {u.chaveAdminValida && <p className="text-xs text-warn">Usa a sua chave de API até {fmt(u.chaveAdminAte!)}</p>}
                </div>
                <label className="flex items-center gap-2 text-xs text-muted">
                  Ativo
                  <Toggle checked={u.ativo} disabled={busy} label={`Ativo: ${u.nome}`}
                    onChange={(v) => run(async () => { await api(`usuarios/${u.id}/ativo`, { method: "PUT", body: JSON.stringify({ ativo: v }) }); await load(); },
                      v ? "Desbloqueado." : "Bloqueado: as sessões dele caíram.")} />
                </label>
                <Button size="sm" variant="outline" onClick={() => setSenha(u)}>Senha temporária</Button>
                <Button size="sm" variant="outline" onClick={() => setChave(u)}>Chave do admin</Button>
                <Button size="sm" variant="danger" onClick={() => setRemover(u)}>Remover</Button>
              </li>
            ))}
          </ul>
        )}
      </Card>

      <Card title="WhatsApp para usuários">
        {whats && (
          <div className="space-y-3">
            <p className="text-xs text-muted">
              Cada usuário conecta o próprio número em WhatsApp (uma instância a mais na Evolution, que gasta memória da VPS).
              O seu número nunca é afetado. {whats.conectados} conectado(s) agora.
            </p>
            <div className="flex flex-wrap items-end gap-4">
              <label className="flex items-center gap-2 text-sm">
                <Toggle checked={whats.ligado} disabled={busy} label="WhatsApp para usuários" onChange={(v) => salvarWhats(v, whats.limite)} />
                {whats.ligado ? "Ligado" : "Desligado"}
              </label>
              <Field label="Limite de números de usuários" className="w-48">
                <input type="number" min={0} max={50} defaultValue={whats.limite} className={inputCls} disabled={busy}
                  onBlur={(e) => { const n = Number(e.target.value); if (n !== whats.limite) salvarWhats(whats.ligado, n); }} />
              </Field>
            </div>
          </div>
        )}
      </Card>

      {novo && <NovoUsuario onClose={() => setNovo(false)} onCreated={async () => { setNovo(false); await load(); setMsg({ kind: "ok", text: "Usuário cadastrado. Passe a senha temporária para ele; no primeiro acesso ele cria a própria." }); }} />}
      {senha && <SenhaTemporaria usuario={senha} onClose={() => setSenha(null)} onSaved={async () => { setSenha(null); await load(); setMsg({ kind: "ok", text: "Senha temporária definida. As sessões dele caíram; no próximo acesso ele troca." }); }} />}
      {chave && <ChaveAdmin usuario={chave} onClose={() => setChave(null)} onSaved={async () => { setChave(null); await load(); }} />}
      {remover && (
        <Modal title="Remover usuário" onClose={() => setRemover(null)}>
          <p className="text-sm">Remover <b>{remover.nome}</b> ({remover.email}) apaga <b>todos os dados</b> dele (documentos, tarefas, lembretes,
            conversas, chaves de IA e o WhatsApp). As mensagens dele em conversas de outros ficam, sem o nome. Não tem volta.</p>
          <div className="mt-4 flex justify-end gap-2">
            <Button variant="ghost" onClick={() => setRemover(null)}>Cancelar</Button>
            <Button variant="danger" disabled={busy} onClick={() => run(async () => {
              await api(`usuarios/${remover.id}`, { method: "DELETE" });
              setRemover(null);
              await load();
            }, "Usuário removido.")}>Remover tudo</Button>
          </div>
        </Modal>
      )}
    </div>
  );
}

function NovoUsuario({ onClose, onCreated }: { onClose: () => void; onCreated: () => void }) {
  const [email, setEmail] = useState("");
  const [nome, setNome] = useState("");
  const [senha, setSenha] = useState("");
  const { busy, msg, run } = useAction();
  return (
    <Modal title="Novo usuário" onClose={onClose}>
      <form className="space-y-3" onSubmit={(e) => { e.preventDefault(); run(async () => { await api("usuarios", { method: "POST", body: JSON.stringify({ email, nome, senha }) }); onCreated(); }); }}>
        <Notice msg={msg} />
        <Field label="E-mail" hint="Para entrar: este e-mail, a senha e o código que chega aqui.">
          <input type="email" required maxLength={255} value={email} onChange={(e) => setEmail(e.target.value)} className={inputCls} autoComplete="off" />
        </Field>
        <Field label="Nome" hint="Aparece nas conversas compartilhadas.">
          <input maxLength={120} value={nome} onChange={(e) => setNome(e.target.value)} className={inputCls} />
        </Field>
        <Field label="Senha temporária" hint="Mínimo 10 caracteres. Ele troca no primeiro acesso.">
          <input type="text" required minLength={10} maxLength={200} value={senha} onChange={(e) => setSenha(e.target.value)} className={inputCls} autoComplete="off" />
        </Field>
        <p className="text-xs text-muted">Para usar o chat, ele cadastra a própria chave de IA em Configurações (ou você libera a sua por um prazo).</p>
        <div className="flex justify-end gap-2">
          <Button type="button" variant="ghost" onClick={onClose}>Cancelar</Button>
          <Button type="submit" disabled={busy || !email || senha.length < 10}>Cadastrar</Button>
        </div>
      </form>
    </Modal>
  );
}

function ChaveAdmin({ usuario, onClose, onSaved }: { usuario: Usuario; onClose: () => void; onSaved: () => void }) {
  const [ate, setAte] = useState(toLocalInput(usuario.chaveAdminAte));
  const { busy, msg, run } = useAction();
  const salvar = (valor: string | null) => run(async () => {
    await api(`usuarios/${usuario.id}/chave-admin`, { method: "PUT", body: JSON.stringify({ ate: valor ? new Date(valor).toISOString() : null }) });
    onSaved();
  });
  return (
    <Modal title={`Chave do admin · ${usuario.nome}`} onClose={onClose}>
      <div className="space-y-3">
        <Notice msg={msg} />
        <p className="text-sm text-muted">
          Até a data escolhida, o chat dele usa as <b>chaves de API do servidor</b> (ANTHROPIC_API_KEY / OPENAI_API_KEY), e o custo é seu.
          A sua assinatura do Claude (CLAUDE_CODE_OAUTH_TOKEN) nunca é usada por outra pessoa: a Anthropic não permite compartilhar.
        </p>
        <Field label="Liberar até">
          <input type="datetime-local" value={ate} onChange={(e) => setAte(e.target.value)} className={inputCls} />
        </Field>
        <div className="flex justify-end gap-2">
          {usuario.chaveAdminAte && <Button variant="danger" disabled={busy} onClick={() => salvar(null)}>Tirar</Button>}
          <Button disabled={busy || !ate} onClick={() => salvar(ate)}>Salvar</Button>
        </div>
      </div>
    </Modal>
  );
}

/** Senha temporária (cadastro antigo sem senha ou "esqueci a senha"): as sessões dele caem e ele troca no próximo acesso. */
function SenhaTemporaria({ usuario, onClose, onSaved }: { usuario: Usuario; onClose: () => void; onSaved: () => void }) {
  const [senha, setSenha] = useState("");
  const { busy, msg, run } = useAction();
  return (
    <Modal title={`Senha temporária · ${usuario.nome}`} onClose={onClose}>
      <form className="space-y-3" onSubmit={(e) => { e.preventDefault(); run(async () => { await api(`usuarios/${usuario.id}/senha`, { method: "PUT", body: JSON.stringify({ senha }) }); onSaved(); }); }}>
        <Notice msg={msg} />
        <Field label="Nova senha temporária" hint="Mínimo 10 caracteres. Passe para ele por um canal seguro.">
          <input type="text" required minLength={10} maxLength={200} value={senha} onChange={(e) => setSenha(e.target.value)} className={inputCls} autoComplete="off" />
        </Field>
        <div className="flex justify-end gap-2">
          <Button type="button" variant="ghost" onClick={onClose}>Cancelar</Button>
          <Button type="submit" disabled={busy || senha.length < 10}>Definir</Button>
        </div>
      </form>
    </Modal>
  );
}
