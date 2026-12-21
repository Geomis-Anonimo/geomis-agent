import { lerJanela, JanelaError, type Janela } from "./janela.js";

export interface Config {
  geomisUrl: URL;
  token: string;
  clusterName: string;
  kubeconfig: string;
  auditFile: string;
  /** WINDOW_START, WINDOW_END e TZ: fora dela a Ponte se desconecta e não lê o cluster. Sem eles, sempre ligada. */
  janela?: Janela;
  /** READ_ONLY=true (padrão do .env.example): a Ponte não tem como escrever no cluster. */
  somenteLeitura: boolean;
}

export class ConfigError extends Error {}

/** Base das rotas da Ponte. O painel só as expõe em /api/ponte/* (fora de /api ele redireciona para o login). */
export function basePonte(geomisUrl: URL): string {
  const caminho = geomisUrl.pathname.replace(/\/+$/, "").replace(/\/api$/, "");
  return `${geomisUrl.origin}${caminho}/api/ponte`;
}

/**
 * Lê o .env. A Ponte só abre conexão de SAÍDA, só para o domínio do Geomis, só por HTTPS (certificado verificado,
 * sem exceção) e com READ_ONLY explícito (true = somente leitura).
 * http:// só vale para localhost/127.0.0.1 (desenvolvimento e testes).
 */
export function loadConfig(env: Record<string, string | undefined>): Config {
  const url = (env.GEOMIS_URL ?? "").trim();
  const token = (env.GEOMIS_TOKEN ?? "").trim();
  if (!url) throw new ConfigError("GEOMIS_URL não informada.");
  let geomisUrl: URL;
  try {
    geomisUrl = new URL(url);
  } catch {
    throw new ConfigError("GEOMIS_URL inválida.");
  }
  const local = geomisUrl.hostname === "localhost" || geomisUrl.hostname === "127.0.0.1";
  if (geomisUrl.protocol !== "https:" && !(local && geomisUrl.protocol === "http:")) {
    throw new ConfigError("GEOMIS_URL precisa ser https:// (a Ponte só conecta com TLS válido).");
  }
  if (geomisUrl.username || geomisUrl.password) throw new ConfigError("GEOMIS_URL não pode ter usuário e senha.");
  if (!/^geo_pt_[0-9a-f]{64}$/.test(token)) throw new ConfigError("GEOMIS_TOKEN ausente ou em formato inválido.");
  const readOnly = (env.READ_ONLY ?? "").trim().toLowerCase();
  if (readOnly !== "true" && readOnly !== "false") {
    throw new ConfigError("READ_ONLY precisa ser true (somente leitura) ou false (permite a escrita com aprovação).");
  }
  const clusterName = (env.CLUSTER_NAME ?? "").trim().slice(0, 60) || "cluster";
  let janela: Janela | undefined;
  try {
    janela = lerJanela(env);
  } catch (e) {
    throw new ConfigError(e instanceof JanelaError ? e.message : "Janela inválida.");
  }
  return {
    geomisUrl,
    token,
    clusterName,
    kubeconfig: (env.KUBECONFIG_PATH ?? "/kube/config").trim(),
    auditFile: (env.AUDIT_FILE ?? "/var/log/ponte/auditoria.log").trim(),
    janela,
    somenteLeitura: readOnly === "true",
  };
}
