import type { KubeApi } from "./kube.js";
import { namespacesDeSecrets, nomeValido, type Politica } from "./policy.js";

export interface AcessoSecrets {
  global: boolean;
  namespaces: string[];
}

/**
 * Confere (só com GET) se a service account da Ponte lê Secrets além do que o Geomis liberou: em todos os namespaces ou em
 * namespaces fora da lista. Só o status HTTP é usado: o corpo (que traria um Secret) é limitado a 4 KB e descartado na hora.
 * O Geomis mostra o aviso na tela do cluster.
 */
export async function verificarAcessoSecrets(kube: KubeApi, p: Politica): Promise<AcessoSecrets> {
  const pode = async (path: string) => {
    try {
      return (await kube.get(path, { maxBytes: 4096, timeoutMs: 8000 })).status === 200;
    } catch {
      return false;
    }
  };
  if (await pode("/api/v1/secrets?limit=1")) return { global: true, namespaces: [] };
  const liberados = new Set(namespacesDeSecrets(p));
  let candidatos: string[] = [];
  try {
    const r = await kube.get("/api/v1/namespaces?limit=100", { maxBytes: 1_000_000, timeoutMs: 8000 });
    if (r.status === 200 && !r.truncated) candidatos = ((JSON.parse(r.body).items ?? []) as any[]).map((i) => String(i?.metadata?.name ?? ""));
  } catch { /* sem lista de namespaces: testa só os de sempre */ }
  if (candidatos.length === 0) candidatos = ["default", "kube-system"];
  const fora = candidatos.filter((n) => nomeValido(n) && !liberados.has(n)).slice(0, 8);
  const achados: string[] = [];
  for (const ns of fora) if (await pode(`/api/v1/namespaces/${encodeURIComponent(ns)}/secrets?limit=1`)) achados.push(ns);
  return { global: false, namespaces: achados };
}
