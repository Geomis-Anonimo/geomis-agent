import type { KubeApi } from "./kube.js";
import { namespacePermitido, SEM_NAMESPACE, type Politica } from "./policy.js";
import { RESUMIDORES, type Item } from "./summarize.js";

const PREFIXO: Record<string, string> = {
  nodes: "/api/v1",
  pods: "/api/v1",
  events: "/api/v1",
  namespaces: "/api/v1",
  deployments: "/apis/apps/v1",
};

/** Caminho de listagem/consulta de um tipo. Só tipos da lista fixa; o resto nunca vira caminho. */
export function caminho(tipo: string, ns?: string, nome?: string): string {
  const base = PREFIXO[tipo];
  if (!base) throw new Error("tipo fora da lista");
  const escopo = SEM_NAMESPACE.has(tipo) || !ns ? "" : `/namespaces/${encodeURIComponent(ns)}`;
  return `${base}${escopo}/${tipo}${nome ? `/${encodeURIComponent(nome)}` : ""}`;
}

/** Escopos de leitura: um por namespace permitido (lista explícita) ou o cluster todo (e filtra os de sistema depois). */
export function escopos(p: Politica, tipo: string): string[] {
  if (SEM_NAMESPACE.has(tipo) || p.namespaces.length === 0) return [""];
  return p.namespaces;
}

const MAX_EVENTOS = 300;

export async function listarTipo(kube: KubeApi, p: Politica, tipo: string): Promise<Item[]> {
  const out: Item[] = [];
  for (const ns of escopos(p, tipo)) {
    const r = await kube.get(`${caminho(tipo, ns)}?limit=3000`, { maxBytes: 8_000_000 });
    if (r.status !== 200 || r.truncated) throw new Error(`listagem de ${tipo} falhou (${r.status}${r.truncated ? ", grande demais" : ""})`);
    const itens: any[] = JSON.parse(r.body).items ?? [];
    for (const o of itens) {
      const item = RESUMIDORES[tipo](o);
      const nsItem = tipo === "namespaces" ? String(item.nome) : String(item.namespace ?? "");
      if (!namespacePermitido(p, nsItem || undefined)) continue;
      out.push(item);
    }
  }
  if (tipo === "events") {
    out.sort((a, b) => String(b.ultima).localeCompare(String(a.ultima)));
    return out.slice(0, MAX_EVENTOS);
  }
  return out;
}
