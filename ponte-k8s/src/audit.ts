import { appendFileSync, mkdirSync, renameSync, statSync } from "node:fs";
import { dirname } from "node:path";

const MAX_BYTES = 5 * 1024 * 1024;

export interface Audit {
  registrar(evento: string, dados?: Record<string, string | number | boolean>): void;
}

/**
 * Log de auditoria local (uma linha JSON por evento). Nunca grava token, kubeconfig nem conteúdo de log/recurso:
 * só o que foi pedido (tipo, namespace, nome) e o resultado.
 */
export function auditoriaEmArquivo(arquivo: string): Audit {
  try {
    mkdirSync(dirname(arquivo), { recursive: true });
  } catch {
    /* sem pasta: cai para stdout */
  }
  return {
    registrar(evento, dados = {}) {
      const linha = JSON.stringify({ t: new Date().toISOString(), evento, ...dados }) + "\n";
      try {
        try {
          if (statSync(arquivo).size > MAX_BYTES) renameSync(arquivo, arquivo + ".1");
        } catch {
          /* arquivo ainda não existe */
        }
        appendFileSync(arquivo, linha, { mode: 0o640 });
      } catch {
        process.stdout.write(linha);
      }
    },
  };
}
