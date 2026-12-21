import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import https from "node:https";
import { parse } from "yaml";

export interface KubeResp {
  status: number;
  body: string;
  truncated: boolean;
}

/** Uma operação de JSON Patch (RFC 6902). */
export interface Op {
  op: "add" | "replace" | "remove" | "test";
  path: string;
  value?: unknown;
}

/**
 * Cliente do cluster. Com READ_ONLY=true SÓ EXISTE GET: o método patch nem é criado, então nem um bug consegue alterar o cluster.
 * Com READ_ONLY=false existe o PATCH (JSON Patch), e só ele: não há POST, PUT nem DELETE. Em testes, é trocado por um falso.
 */
export interface KubeApi {
  get(path: string, o?: { timeoutMs?: number; maxBytes?: number }): Promise<KubeResp>;
  watch(path: string, onLinha: (linha: string) => void, sinal: AbortSignal): Promise<void>;
  patch?(path: string, ops: Op[], o?: { dryRun?: boolean; timeoutMs?: number; maxBytes?: number }): Promise<KubeResp>;
}

interface Alvo {
  host: string;
  port: number;
  ca?: Buffer;
  cert?: Buffer;
  key?: Buffer;
  token?: string;
}

function dados(b64?: string, arquivo?: string, base?: string): Buffer | undefined {
  if (b64) return Buffer.from(b64, "base64");
  if (arquivo) return readFileSync(resolve(base ?? ".", arquivo));
  return undefined;
}

/** Lê o kubeconfig (de uma service account somente leitura). Recusa TLS sem verificação e métodos de login por comando. */
export function lerKubeconfig(caminho: string): Alvo {
  const doc = parse(readFileSync(caminho, "utf8")) as any;
  const base = dirname(caminho);
  const ctxNome = doc["current-context"];
  const ctx = (doc.contexts ?? []).find((c: any) => c.name === ctxNome)?.context ?? doc.contexts?.[0]?.context;
  if (!ctx) throw new Error("kubeconfig sem contexto.");
  const cl = (doc.clusters ?? []).find((c: any) => c.name === ctx.cluster)?.cluster;
  const us = (doc.users ?? []).find((u: any) => u.name === ctx.user)?.user ?? {};
  if (!cl?.server) throw new Error("kubeconfig sem servidor.");
  if (cl["insecure-skip-tls-verify"]) throw new Error("kubeconfig com insecure-skip-tls-verify não é aceito: informe o CA do cluster.");
  if (us.exec || us["auth-provider"]) throw new Error("kubeconfig com login por comando não é suportado: use uma service account com token.");
  const url = new URL(cl.server);
  return {
    host: url.hostname,
    port: Number(url.port || 443),
    ca: dados(cl["certificate-authority-data"], cl["certificate-authority"], base),
    cert: dados(us["client-certificate-data"], us["client-certificate"], base),
    key: dados(us["client-key-data"], us["client-key"], base),
    token: us.token ?? (us.tokenFile ? readFileSync(resolve(base, us.tokenFile), "utf8").trim() : undefined),
  };
}

export function clienteKube(alvo: Alvo, somenteLeitura = true): KubeApi {
  const opts = (path: string): https.RequestOptions => ({
    host: alvo.host,
    port: alvo.port,
    path,
    method: "GET", // único método que existe neste arquivo
    ca: alvo.ca,
    cert: alvo.cert,
    key: alvo.key,
    headers: { Accept: "application/json", ...(alvo.token ? { Authorization: `Bearer ${alvo.token}` } : {}) },
  });
  const pedir = (ro: https.RequestOptions, corpo: string | undefined, o: { timeoutMs?: number; maxBytes?: number }): Promise<KubeResp> => {
      const maxBytes = o.maxBytes ?? 2_000_000;
      return new Promise((ok, falha) => {
        const req = https.request(ro, (res) => {
          const partes: Buffer[] = [];
          let total = 0;
          let truncated = false;
          res.on("data", (b: Buffer) => {
            if (truncated) return;
            total += b.length;
            if (total > maxBytes) {
              truncated = true;
              partes.push(b.subarray(0, Math.max(0, b.length - (total - maxBytes))));
              res.destroy();
              return;
            }
            partes.push(b);
          });
          const fim = () => ok({ status: res.statusCode ?? 0, body: Buffer.concat(partes).toString("utf8"), truncated });
          res.on("end", fim);
          res.on("close", () => truncated && fim());
          res.on("error", () => truncated && fim());
        });
        req.setTimeout(o.timeoutMs ?? 15_000, () => req.destroy(new Error("tempo esgotado ao falar com o cluster")));
        req.on("error", falha);
        req.end(corpo);
      });
  };
  const api: KubeApi = {
    get(path, o = {}) {
      return pedir(opts(path), undefined, o);
    },
    watch(path, onLinha, sinal) {
      return new Promise((ok, falha) => {
        const req = https.request(opts(path), (res) => {
          if ((res.statusCode ?? 0) >= 300) {
            res.resume();
            return falha(new Error(`watch recusado (${res.statusCode})`));
          }
          let resto = "";
          res.setEncoding("utf8");
          res.on("data", (d: string) => {
            resto += d;
            let i: number;
            while ((i = resto.indexOf("\n")) >= 0) {
              const l = resto.slice(0, i).trim();
              resto = resto.slice(i + 1);
              if (l) onLinha(l);
            }
            if (resto.length > 1_000_000) resto = "";
          });
          res.on("end", ok);
          res.on("error", falha);
        });
        sinal.addEventListener("abort", () => req.destroy(), { once: true });
        req.on("error", (e) => (sinal.aborted ? ok() : falha(e)));
        req.end();
      });
    },
  };
  if (!somenteLeitura) {
    api.patch = (path, ops, o = {}) => {
      const corpo = JSON.stringify(ops);
      const base = opts(`${path}${o.dryRun ? "?dryRun=All" : ""}`);
      const headers = { ...(base.headers as Record<string, string>), "Content-Type": "application/json-patch+json", "Content-Length": String(Buffer.byteLength(corpo)) };
      return pedir({ ...base, method: "PATCH", headers }, corpo, o);
    };
  }
  return api;
}
