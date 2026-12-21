/** Regras de leitura (as mesmas do Geomis, repetidas aqui: a Ponte não confia só no que chega). */
export const TIPOS = [
  "nodes", "pods", "deployments", "events", "namespaces",
  "statefulsets", "daemonsets", "jobs", "cronjobs", "configmaps", "secrets", "services", "ingresses", "pvcs", "pvs", "storageclasses",
] as const;
export type Tipo = (typeof TIPOS)[number];
export const VERBOS_PERMITIDOS = new Set(["get", "list", "watch"]);
export const NAMESPACES_SISTEMA = new Set(["kube-system", "kube-public", "kube-node-lease"]);
export const SEM_NAMESPACE = new Set<string>(["nodes", "namespaces", "pvs", "storageclasses"]);
const NOME = /^[a-z0-9]([-a-z0-9.]{0,251}[a-z0-9])?$/;
const CHAVE = /^[-._a-zA-Z0-9]{1,253}$/;
const ENV = /^[-._a-zA-Z][-._a-zA-Z0-9]{0,252}$/;

export interface Politica {
  namespaces: string[]; // vazio = todos, menos os de sistema
  tipos: string[];
  /** Namespaces de onde listar Secrets (sem eles, nenhum Secret é lido). */
  secretsNamespaces?: string[];
  /** Permite devolver o valor de UMA chave (o Geomis só pede com a senha do admin). */
  revelarSecrets?: boolean;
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

/** Namespaces de onde Secrets podem ser lidos: a lista de Secrets que também passa pela lista geral. */
export function namespacesDeSecrets(p: Politica): string[] {
  return (p.secretsNamespaces ?? []).filter((n) => nomeValido(n) && namespacePermitido(p, n));
}

/** null = pode. Senão, o motivo da recusa (vai para a auditoria e para o Geomis). */
export function recusa(p: Politica, ped: Pedido): string | null {
  if (!VERBOS_PERMITIDOS.has(ped.verbo)) return `verbo "${String(ped.verbo).slice(0, 20)}" recusado: a Ponte é somente leitura (get, list, watch)`;
  if (ped.nome !== undefined && ped.nome !== "" && !nomeValido(ped.nome)) return "nome inválido";
  if (ped.namespace && !nomeValido(ped.namespace)) return "namespace inválido";

  if (ped.tipo === "secrets/valor") {
    if (ped.verbo !== "get") return "revelar só por get";
    if (!p.revelarSecrets) return "revelar valores de Secrets está desligado neste cluster";
    if (!tipoPermitido(p, "secrets")) return "secrets fora da lista";
    if (!ped.namespace || !ped.nome) return "namespace e nome obrigatórios";
    if (!namespacesDeSecrets(p).includes(ped.namespace)) return `namespace "${ped.namespace}" fora da lista de Secrets`;
    if (typeof ped.params?.chave !== "string" || !CHAVE.test(ped.params.chave)) return "chave inválida";
    return null;
  }
  if (ped.tipo === "env/valor") {
    if (ped.verbo !== "get") return "revelar só por get";
    if (!p.revelarSecrets) return "revelar valores está desligado neste cluster";
    const recurso = ped.params?.recurso;
    if (recurso !== "pods" && recurso !== "deployments") return "só pods e deployments";
    if (!tipoPermitido(p, recurso)) return `${recurso} fora da lista`;
    if (!ped.namespace || !ped.nome) return "namespace e nome obrigatórios";
    if (!namespacePermitido(p, ped.namespace)) return `namespace "${ped.namespace}" fora da lista`;
    if (!nomeValido(ped.params?.container)) return "container inválido";
    if (typeof ped.params?.env !== "string" || !ENV.test(ped.params.env)) return "variável inválida";
    return null;
  }

  const base = ped.tipo === "pods/log" ? "pods" : ped.tipo;
  if (ped.tipo !== "pods/log" && !tipoPermitido(p, ped.tipo)) return `tipo "${String(ped.tipo).slice(0, 30)}" fora da lista`;
  if (ped.tipo === "pods/log" && !tipoPermitido(p, "pods")) return "pods fora da lista";
  if (!SEM_NAMESPACE.has(base)) {
    if (!ped.namespace) return "namespace obrigatório";
    if (!namespacePermitido(p, ped.namespace)) return `namespace "${ped.namespace}" fora da lista`;
  }
  if (base === "secrets" && ped.verbo === "get" && !namespacesDeSecrets(p).includes(ped.namespace ?? "")) return `namespace "${ped.namespace}" fora da lista de Secrets`;
  if (base === "namespaces" && ped.nome && !namespacePermitido(p, ped.nome)) return `namespace "${ped.nome}" fora da lista`;
  if (ped.tipo === "pods/log" && !ped.nome) return "nome do pod obrigatório";
  if (ped.verbo === "get" && !ped.nome) return "nome obrigatório";
  return null;
}
