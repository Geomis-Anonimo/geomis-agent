import type { Audit } from "../src/audit.js";
import type { KubeApi, KubeResp } from "../src/kube.js";

export function auditFalsa() {
  const eventos: Array<Record<string, unknown>> = [];
  const audit: Audit = { registrar: (evento, dados = {}) => { eventos.push({ evento, ...dados }); } };
  return { audit, eventos };
}

export function kubeFalso(respostas: Record<string, Partial<KubeResp> & { body: string }> = {}) {
  const chamadas: string[] = [];
  const kube: KubeApi = {
    async get(path) {
      chamadas.push(path);
      const chave = Object.keys(respostas).find((k) => path.startsWith(k));
      const r = chave ? respostas[chave] : { body: "{}", status: 404 };
      return { status: r.status ?? 200, body: r.body, truncated: r.truncated ?? false };
    },
    async watch() {},
  };
  return { kube, chamadas };
}
