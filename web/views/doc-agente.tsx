"use client";

import { useEffect, useState } from "react";
import { api } from "@/lib/api";
import { Button, Field, Notice, inputCls, useAction } from "@/components/ui";

/** Configurações › Documentação do agente (REGRAS.md 15.3): a pasta de Documentos com um README por módulo. */
type Estado = { pasta: string; ativo: boolean; modulos: string[] };

export function DocAgente() {
  const [estado, setEstado] = useState<Estado | null>(null);
  const [pasta, setPasta] = useState("");
  const { busy, msg, setMsg, run } = useAction();

  useEffect(() => {
    api<Estado>("doc-agente").then((e) => { setEstado(e); setPasta(e.pasta); }).catch((e: Error) => setMsg({ kind: "err", text: e.message }));
  }, [setMsg]);

  async function salvar() {
    const e = await run(() => api<Estado>("doc-agente", { method: "PUT", body: JSON.stringify({ pasta }) }), "Salvo.");
    if (e) { setEstado(e); setPasta(e.pasta); }
  }

  return (
    <div className="space-y-3">
      <Field label="Pasta de documentação do agente" hint="Pasta de Documentos com um README por módulo em projects/<módulo>/README.md. Ex.: empresa/agente. Vazio desliga.">
        <input className={inputCls} value={pasta} maxLength={500} onChange={(e) => setPasta(e.target.value)} placeholder="empresa/agente" />
      </Field>
      {estado && estado.pasta && (
        <p className="text-xs text-muted">
          {estado.ativo
            ? `Ativa. Módulos encontrados: ${estado.modulos.length ? estado.modulos.join(", ") : "nenhum (crie pastas em projects/)"}.`
            : "Esta pasta não existe em Documentos: nada foi ativado."}
        </p>
      )}
      <p className="text-xs text-muted">
        Com a pasta ativa, o Geomis mantém o README do módulo em dia e, ao aprovar uma evolução, atualiza o README do módulo escolhido
        (ou cria uma tarefa no board se não conseguir).
      </p>
      <Notice msg={msg} onClose={() => setMsg(null)} />
      <div className="flex justify-end"><Button size="sm" disabled={busy || pasta.trim() === (estado?.pasta ?? "")} onClick={salvar}>Salvar</Button></div>
    </div>
  );
}
