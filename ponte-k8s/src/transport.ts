import type { Audit } from "./audit.js";
import { basePonte, type Config } from "./config.js";
import type { Resposta } from "./handler.js";
import type { Pedido, Politica } from "./policy.js";

/** Espera com recuo exponencial e jitter (metade a 100% do atraso), de 1 s até 60 s. */
export function atrasoBackoff(tentativa: number, aleatorio: () => number = Math.random): number {
  const base = Math.min(60_000, 1000 * 2 ** Math.min(tentativa, 6));
  return Math.round(base / 2 + aleatorio() * (base / 2));
}

export interface Ligacao {
  politica(): Politica;
  conectada(): boolean;
}

export interface Deps {
  fetch?: typeof fetch;
  dormir?: (ms: number, sinal: AbortSignal) => Promise<void>;
  aleatorio?: () => number;
  /** A cada vez que (re)conecta com sucesso. */
  aoConectar?: () => void;
  tratar(p: Pedido): Promise<Resposta>;
  /** Campos extras no corpo de /conectar e /poll (ex.: acessoSecrets). */
  extra?(): Record<string, unknown>;
  audit: Audit;
  aoPolitica(p: Politica): void;
}

const POLL_TIMEOUT_MS = 40_000; // o Geomis segura ~25 s; passou disso, a conexão está morta
const PING_A_CADA_MS = 30_000;

const dormirPadrao = (ms: number, sinal: AbortSignal) =>
  new Promise<void>((ok) => {
    const t = setTimeout(ok, ms);
    sinal.addEventListener("abort", () => { clearTimeout(t); ok(); }, { once: true });
  });

class NaoAutorizado extends Error {}
/** O Geomis recusou porque o cluster está fora da janela de conexão (423). Não é erro de token. */
class ForaDaJanelaGeomis extends Error {}

/** O fetch do Node só diz "fetch failed"; o motivo real (DNS, TLS, redirecionamento) vem em cause. */
function motivo(e: unknown): string {
  if (!(e instanceof Error)) return "erro";
  const causa = e.cause instanceof Error ? e.cause.message : "";
  return (causa ? `${e.message}: ${causa}` : e.message).slice(0, 150);
}

/**
 * Conexão de SAÍDA com o Geomis por HTTPS (long polling): a Ponte pergunta "tem pedido?", o Geomis segura até ~25 s e
 * responde. Funciona atrás de qualquer proxy e não abre porta de entrada. Reconecta sozinha (backoff + jitter);
 * detecta conexão morta (40 s sem resposta); só fala com o host de GEOMIS_URL, sem seguir redirecionamentos e com TLS verificado.
 * (WebSocket fica para uma próxima fase: o painel passa por um BFF que não repassa WebSocket.)
 */
export async function executar(cfg: Config, deps: Deps, sinal: AbortSignal): Promise<void> {
  const f = deps.fetch ?? fetch;
  const dormir = deps.dormir ?? dormirPadrao;
  const rnd = deps.aleatorio ?? Math.random;
  const base = basePonte(cfg.geomisUrl);
  let pingMs: number | undefined;
  let falhas = 0;

  async function chamar(rota: string, corpo: unknown, timeoutMs: number, atravessaSessao = false): Promise<any> {
    const url = new URL(base + rota);
    if (url.host !== cfg.geomisUrl.host) throw new Error("host inesperado"); // só o domínio do Geomis
    const res = await f(url, {
      method: "POST",
      redirect: "error",
      headers: { "Content-Type": "application/json", "X-Ponte-Token": cfg.token },
      body: JSON.stringify(corpo),
      signal: atravessaSessao ? AbortSignal.timeout(timeoutMs) : AbortSignal.any([sinal, AbortSignal.timeout(timeoutMs)]),
    });
    if (res.status === 423) throw new ForaDaJanelaGeomis();
    if (res.status === 401 || res.status === 403) throw new NaoAutorizado();
    if (res.status === 204 || res.status === 410) return null;
    if (!res.ok) throw new Error(`Geomis respondeu ${res.status}`);
    return res.json().catch(() => ({}));
  }

  async function responder(resposta: Resposta) {
    const { aplicacao, ...r } = resposta;
    // sessão encerrada (ex.: janela fechou): leitura em andamento é descartada; o resultado de uma aplicação é sempre entregue
    if (sinal.aborted && !aplicacao) return;
    try {
      await chamar("/resposta", r, 15_000, aplicacao);
    } catch (e) {
      deps.audit.registrar("resposta_nao_entregue", { erro: motivo(e) });
    }
  }

  async function medirPing() {
    const t = Date.now();
    try {
      await chamar("/conectar", { pingMs, ...(deps.extra?.() ?? {}) }, 10_000);
      pingMs = Date.now() - t;
    } catch { /* o laço principal trata */ }
  }

  while (!sinal.aborted) {
    try {
      const t0 = Date.now();
      const oi = await chamar("/conectar", { pingMs, ...(deps.extra?.() ?? {}) }, 15_000);
      pingMs = Date.now() - t0;
      if (oi?.politica) deps.aoPolitica(oi.politica);
      deps.audit.registrar("conectou", { pingMs });
      console.log(`Conectada ao Geomis (ping ${pingMs} ms).`);
      deps.aoConectar?.();
      falhas = 0;
      const ping = setInterval(() => { void medirPing(); }, PING_A_CADA_MS);
      try {
        while (!sinal.aborted) {
          const r = await chamar("/poll", { pingMs, ...(deps.extra?.() ?? {}) }, POLL_TIMEOUT_MS);
          falhas = 0;
          if (r?.politica) deps.aoPolitica(r.politica);
          for (const p of (r?.pedidos ?? []) as Pedido[]) {
            // cada pedido corre em paralelo; a resposta volta por /ponte/resposta
            void deps.tratar(p).then(responder).catch(() => {});
          }
        }
      } finally {
        clearInterval(ping);
      }
    } catch (e) {
      if (sinal.aborted) break;
      falhas++;
      if (e instanceof ForaDaJanelaGeomis) {
        deps.audit.registrar("geomis_fora_da_janela");
        console.log("O Geomis informou que este cluster está fora da janela de conexão. Aguardando.");
        await dormir(30_000, sinal);
      } else if (e instanceof NaoAutorizado) {
        deps.audit.registrar("token_recusado", { tentativa: falhas });
        console.error("O Geomis recusou o token (401/403). Confira GEOMIS_TOKEN ou gere um token novo em DevOps.");
        await dormir(Math.max(30_000, atrasoBackoff(falhas + 3, rnd)), sinal); // token revogado: não martela o Geomis
      } else {
        deps.audit.registrar("desconectou", { tentativa: falhas, erro: motivo(e) });
        console.error(`Sem conexão com o Geomis (tentativa ${falhas}): ${motivo(e)}`);
        await dormir(atrasoBackoff(falhas - 1, rnd), sinal);
      }
    }
  }
}
