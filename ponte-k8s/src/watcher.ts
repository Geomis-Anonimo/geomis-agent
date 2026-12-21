import type { Audit } from "./audit.js";
import type { KubeApi } from "./kube.js";
import { caminho, escopos, listarTipo } from "./leitura.js";
import { namespacesDeSecrets, TIPOS, type Politica } from "./policy.js";
import type { Item } from "./summarize.js";

export interface Observacao {
  parar(): void;
  /** Depois de reconectar ao Geomis: manda tudo de novo (ele esquece as fotos quando a Ponte some). */
  reenviar(): void;
}

const DEBOUNCE_MS = 1500;
const IGNORAR_INICIO_MS = 3000;
const RENOVAR_MS = 60_000;
const WATCH_SEGUNDOS = 300;

const dormir = (ms: number, sinal: AbortSignal) =>
  new Promise<void>((ok) => {
    const t = setTimeout(ok, ms);
    sinal.addEventListener("abort", () => { clearTimeout(t); ok(); }, { once: true });
  });

/**
 * Observa o cluster (watch) e empurra a foto resumida de cada tipo quando algo muda. A mudança só dispara uma nova
 * listagem (com atraso de 1,5 s para juntar rajadas); foto igual à anterior não é enviada de novo.
 */
export function observar(kube: KubeApi, politica: () => Politica, empurrar: (tipo: string, itens: Item[]) => Promise<void>, audit: Audit): Observacao {
  const ctl = new AbortController();
  const ultimo = new Map<string, string>();
  const forcar = new Set<string>();
  const acoes = new Map<string, () => Promise<void>>();

  async function ciclo(tipo: string) {
    let falhas = 0;
    while (!ctl.signal.aborted) {
      const p = politica();
      if (!p.tipos.includes(tipo) || (tipo === "secrets" && namespacesDeSecrets(p).length === 0)) { await dormir(5000, ctl.signal); continue; }
      let ocupado = false;
      let sujo = false;
      const atualizar = async () => {
        if (ocupado) { sujo = true; return; }
        ocupado = true;
        try {
          do {
            sujo = false;
            const itens = await listarTipo(kube, politica(), tipo);
            const chave = JSON.stringify(itens);
            if (forcar.delete(tipo) || ultimo.get(tipo) !== chave) {
              await empurrar(tipo, itens);
              ultimo.set(tipo, chave);
            }
          } while (sujo);
        } finally { ocupado = false; }
      };
      acoes.set(tipo, atualizar);
      try {
        await atualizar();
        falhas = 0;
        if (tipo === "secrets") {
          // Secrets: sem watch (o fluxo de eventos traria os valores até a Ponte); só releitura periódica do resumo
          await dormir(RENOVAR_MS, ctl.signal);
          continue;
        }
        const inicio = Date.now();
        let timer: NodeJS.Timeout | undefined;
        const agendar = () => {
          if (Date.now() - inicio < IGNORAR_INICIO_MS || timer) return;
          timer = setTimeout(() => { timer = undefined; atualizar().catch(() => {}); }, DEBOUNCE_MS);
        };
        const renovar = setInterval(() => atualizar().catch(() => {}), RENOVAR_MS);
        const sessao = new AbortController();
        ctl.signal.addEventListener("abort", () => sessao.abort(), { once: true });
        try {
          const escs = escopos(p, tipo);
          if (escs.length > 5) { await dormir(15_000, ctl.signal); continue; } // namespaces demais: só renovação periódica
          await Promise.all(escs.map((ns) =>
            kube.watch(`${caminho(tipo, ns)}?watch=1&allowWatchBookmarks=false&timeoutSeconds=${WATCH_SEGUNDOS}`, (linha) => {
              if (!linha.includes('"BOOKMARK"')) agendar();
            }, sessao.signal)));
        } finally {
          clearInterval(renovar);
          if (timer) clearTimeout(timer);
          sessao.abort();
        }
      } catch (e) {
        falhas++;
        if (falhas === 1 || falhas % 10 === 0) audit.registrar("observacao_falhou", { tipo, erro: e instanceof Error ? e.message.slice(0, 150) : "erro" });
        await dormir(Math.min(60_000, 2000 * 2 ** Math.min(falhas, 5)), ctl.signal);
      }
    }
  }

  for (const t of TIPOS) ciclo(t).catch(() => {});
  return {
    parar: () => ctl.abort(),
    reenviar: () => TIPOS.forEach((t) => { forcar.add(t); acoes.get(t)?.().catch(() => {}); }),
  };
}
