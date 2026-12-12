"use client";

import { useState } from "react";
import { api } from "@/lib/api";
import { loadMe } from "@/lib/me";
import { Button, Field, Notice, inputCls, useAction } from "@/components/ui";

/** Mesmas regras do backend (SenhaService.validar); o backend é quem decide. */
function problema(nova: string, confirma: string): string | null {
  if (nova.length < 10) return "A nova senha precisa ter pelo menos 10 caracteres.";
  if (new TextEncoder().encode(nova).length > 72) return "A senha passa do tamanho máximo (72 bytes).";
  if (nova !== confirma) return "A confirmação não é igual à nova senha.";
  return null;
}

/** Formulário de troca de senha (REGRAS.md 10.4). As outras sessões caem depois da troca. */
export function TrocarSenhaForm({ onDone }: { onDone?: () => void }) {
  const [atual, setAtual] = useState("");
  const [nova, setNova] = useState("");
  const [confirma, setConfirma] = useState("");
  const { busy, msg, setMsg, run } = useAction();

  async function salvar(e: React.FormEvent) {
    e.preventDefault();
    const p = problema(nova, confirma);
    if (p) return setMsg({ kind: "err", text: p });
    const ok = await run(async () => {
      await api("me/senha", { method: "PUT", body: JSON.stringify({ atual, nova }) });
      return true;
    }, "Senha trocada. As outras sessões foram encerradas.");
    if (ok) {
      setAtual(""); setNova(""); setConfirma("");
      await loadMe(true).catch(() => {});
      onDone?.();
    }
  }

  return (
    <form onSubmit={salvar} className="space-y-3">
      <Notice msg={msg} onClose={() => setMsg(null)} />
      <Field label="Senha atual">
        <input type="password" autoComplete="current-password" maxLength={200} required value={atual}
          onChange={(e) => setAtual(e.target.value)} className={inputCls} />
      </Field>
      <Field label="Nova senha (mínimo 10 caracteres)">
        <input type="password" autoComplete="new-password" maxLength={200} required value={nova}
          onChange={(e) => setNova(e.target.value)} className={inputCls} />
      </Field>
      <Field label="Confirme a nova senha">
        <input type="password" autoComplete="new-password" maxLength={200} required value={confirma}
          onChange={(e) => setConfirma(e.target.value)} className={inputCls} />
      </Field>
      <Button type="submit" disabled={busy || !atual || !nova || !confirma}>{busy ? "Salvando…" : "Trocar senha"}</Button>
    </form>
  );
}

/** Tela que bloqueia o painel enquanto a senha for a inicial ou a temporária dada pelo admin. */
export function TrocaObrigatoria({ onLogout }: { onLogout: () => void }) {
  return (
    <main className="flex min-h-dvh items-center justify-center bg-ground px-6">
      <div className="w-full max-w-sm rounded-xl border border-line bg-panel p-6">
        <h1 className="font-display text-2xl font-semibold tracking-tight">Crie a sua senha</h1>
        <p className="mt-2 text-sm text-muted">
          Você entrou com uma senha inicial ou temporária. Escolha uma senha nova para continuar.
        </p>
        <div className="mt-5">
          <TrocarSenhaForm onDone={() => window.location.reload()} />
        </div>
        <button onClick={onLogout} className="mt-4 text-sm text-muted hover:text-ink">Sair</button>
      </div>
    </main>
  );
}
