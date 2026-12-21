/** Regras de leitura da fase 1 (as mesmas do Geomis, repetidas aqui: a Ponte não confia só no que chega). */
export const TIPOS = ["nodes", "pods", "deployments", "events", "namespaces"] as const;
export type Tipo = (typeof TIPOS)[number];
export const VERBOS_PERMITIDOS = new Set(["get", "list", "watch"]);
export const NAMESPACES_SISTEMA = new Set(["kube-system", "kube-public", "kube-node-lease"]);
export const SEM_NAMESPACE = new Set<string>(["nodes", "namespaces"]);
const NOME = /^[a-z0-9]([-a-z0-9.]{0,251}[a-z0-9])?$/;

export interface Politica {
  namespaces: string[]; // vazio = todos, menos os de sistema
  tipos: string[];
}

export interface Pedido {
  id: string;
  verbo: string;
  tipo: string;
  namespace?: string;
  nome?: string;
  params?: Record<string, unknown>;
}

export function nomeValido(s: unknown): s is string {
  return typeof s === "string" && NOME.test(s);
}

export function namespacePermitido(p: Politica, ns: string | undefined): boolean {
  if (!ns) return true;
  if (p.namespaces.length === 0) return !NAMESPACES_SISTEMA.has(ns);
  return p.namespaces.includes(ns);
}

export function tipoPermitido(p: Politica, tipo: string): boolean {
  return (TIPOS as readonly string[]).includes(tipo) && p.tipos.includes(tipo);
}

/** null = pode. Senão, o motivo da recusa (vai para a auditoria e para o Geomis). */
export function recusa(p: Politica, ped: Pedido): string | null {
  if (!VERBOS_PERMITIDOS.has(ped.verbo)) return `verbo "${String(ped.verbo).slice(0, 20)}" recusado: a Ponte é somente leitura (get, list, watch)`;
  const base = ped.tipo === "pods/log" ? "pods" : ped.tipo;
  if (ped.tipo !== "pods/log" && !tipoPermitido(p, ped.tipo)) return `tipo "${String(ped.tipo).slice(0, 30)}" fora da lista`;
  if (ped.tipo === "pods/log" && !tipoPermitido(p, "pods")) return "pods fora da lista";
  if (ped.nome !== undefined && ped.nome !== "" && !nomeValido(ped.nome)) return "nome inválido";
  if (ped.namespace && !nomeValido(ped.namespace)) return "namespace inválido";
  if (!SEM_NAMESPACE.has(base)) {
    if (!ped.namespace) return "namespace obrigatório";
    if (!namespacePermitido(p, ped.namespace)) return `namespace "${ped.namespace}" fora da lista`;
  }
  if (base === "namespaces" && ped.nome && !namespacePermitido(p, ped.nome)) return `namespace "${ped.nome}" fora da lista`;
  if (ped.tipo === "pods/log" && !ped.nome) return "nome do pod obrigatório";
  if (ped.verbo === "get" && !ped.nome) return "nome obrigatório";
  return null;
}
