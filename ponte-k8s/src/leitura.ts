import type { KubeApi } from "./kube.js";
import { namespacePermitido, namespacesDeSecrets, SEM_NAMESPACE, type Politica } from "./policy.js";
import { RESUMIDORES, type Item } from "./summarize.js";

const PREFIXO: Record<string, string> = {
  nodes: "/api/v1",
  pods: "/api/v1",
  events: "/api/v1",
  namespaces: "/api/v1",
  configmaps: "/api/v1",
  secrets: "/api/v1",
  services: "/api/v1",
  pvcs: "/api/v1",
  pvs: "/api/v1",
  deployments: "/apis/apps/v1",
  statefulsets: "/apis/apps/v1",
  daemonsets: "/apis/apps/v1",
  jobs: "/apis/batch/v1",
  cronjobs: "/apis/batch/v1",
  ingresses: "/apis/networking.k8s.io/v1",
  storageclasses: "/apis/storage.k8s.io/v1",
};
/** Nome do recurso na API do Kubernetes quando difere do id usado pelo Geomis. */
const RECURSO: Record<string, string> = { pvcs: "persistentvolumeclaims", pvs: "persistentvolumes" };

/** Caminho de listagem/consulta de um tipo. Só tipos da lista fixa; o resto nunca vira caminho. */
export function caminho(tipo: string, ns?: string, nome?: string): string {
  const base = PREFIXO[tipo];
  if (!base) throw new Error("tipo fora da lista");
  const escopo = SEM_NAMESPACE.has(tipo) || !ns ? "" : `/namespaces/${encodeURIComponent(ns)}`;
  return `${base}${escopo}/${RECURSO[tipo] ?? tipo}${nome ? `/${encodeURIComponent(nome)}` : ""}`;
}

/** Escopos de leitura: um por namespace permitido (lista explícita) ou o cluster todo (e filtra os de sistema depois). */
export function escopos(p: Politica, tipo: string): string[] {
  if (tipo === "secrets") return namespacesDeSecrets(p); // Secrets: só os namespaces liberados (sem eles, nada é lido)
  if (SEM_NAMESPACE.has(tipo) || p.namespaces.length === 0) return [""];
  return p.namespaces;
}

const MAX_EVENTOS = 300;
const POR_PAGINA = 500;
const MAX_PAGINAS = 20; // até 10 mil itens por tipo; o Geomis guarda até 5000

export async function listarTipo(kube: KubeApi, p: Politica, tipo: string): Promise<Item[]> {
  const out: Item[] = [];
  for (const ns of escopos(p, tipo)) {
    let cont = "";
    for (let pagina = 0; pagina < MAX_PAGINAS; pagina++) {
      const r = await kube.get(`${caminho(tipo, ns)}?limit=${POR_PAGINA}${cont ? `&continue=${encodeURIComponent(cont)}` : ""}`, { maxBytes: 16_000_000 });
      if (r.status !== 200 || r.truncated) throw new Error(`listagem de ${tipo} falhou (${r.status}${r.truncated ? ", grande demais" : ""})`);
      const doc = JSON.parse(r.body);
      for (const o of (doc.items ?? []) as any[]) {
        const item = RESUMIDORES[tipo](o);
        const nsItem = tipo === "namespaces" ? String(item.nome) : String(item.namespace ?? "");
        if (!namespacePermitido(p, nsItem || undefined)) continue;
        out.push(item);
      }
      cont = typeof doc.metadata?.continue === "string" ? doc.metadata.continue : "";
      if (!cont) break;
    }
  }
  if (tipo === "events") {
    out.sort((a, b) => String(b.ultima).localeCompare(String(a.ultima)));
    return out.slice(0, MAX_EVENTOS);
  }
  return out;
}
