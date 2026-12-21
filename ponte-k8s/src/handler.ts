import type { Audit } from "./audit.js";
import type { KubeApi } from "./kube.js";
import { caminho } from "./leitura.js";
import { listarTipo } from "./leitura.js";
import { mascarar, mascararObjeto } from "./mask.js";
import { recusa, type Pedido, type Politica } from "./policy.js";

export interface Resposta {
  id: string;
  ok: boolean;
  status: number;
  dados?: unknown;
  erro?: string;
  motivo?: "recusado";
}

export const LIMITES = { porMinuto: 150, maxBytesObjeto: 1_500_000, maxBytesLog: 262_144, linhasMax: 1000, linhasPadrao: 200, timeoutMs: 15_000 };

/**
 * Atende um pedido de leitura do Geomis. Ordem: verbo → tipo → namespace → nome → taxa → cluster → tamanho → máscara.
 * Tudo que for recusado é registrado na auditoria local e devolvido com motivo "recusado".
 */
export function criarHandler(kube: KubeApi, audit: Audit, politica: () => Politica, agora: () => number = Date.now) {
  const recentes: number[] = [];

  return async function tratar(ped: Pedido): Promise<Resposta> {
    const id = String(ped?.id ?? "");
    const alvo = `${ped?.tipo ?? "?"} ${ped?.namespace ?? ""}/${ped?.nome ?? ""}`.slice(0, 200);
    const nega = (status: number, erro: string, motivo?: "recusado"): Resposta => {
      audit.registrar(motivo ? "recusado" : "erro", { verbo: String(ped?.verbo ?? "?").slice(0, 20), alvo, motivo: erro.slice(0, 200) });
      return { id, ok: false, status, erro, motivo };
    };
    if (!id || typeof ped !== "object") return nega(400, "pedido inválido", "recusado");

    const motivo = recusa(politica(), ped);
    if (motivo) return nega(403, motivo, "recusado");
    if (ped.verbo === "watch") return nega(403, "watch é feito pela própria Ponte, não por pedido", "recusado");

    const t = agora();
    while (recentes.length && t - recentes[0] > 60_000) recentes.shift();
    if (recentes.length >= LIMITES.porMinuto) return nega(429, "limite de leituras por minuto da Ponte", "recusado");
    recentes.push(t);

    try {
      if (ped.verbo === "list") {
        const itens = await listarTipo(kube, politica(), ped.tipo);
        audit.registrar("leitura", { verbo: "list", alvo: ped.tipo, itens: itens.length });
        return { id, ok: true, status: 200, dados: { itens: itens.slice(0, 500) } };
      }
      if (ped.tipo === "pods/log") {
        const linhas = Math.max(1, Math.min(Number(ped.params?.linhas ?? LIMITES.linhasPadrao) || LIMITES.linhasPadrao, LIMITES.linhasMax));
        const cont = typeof ped.params?.container === "string" && ped.params.container ? `&container=${encodeURIComponent(ped.params.container)}` : "";
        const path = `${caminho("pods", ped.namespace, ped.nome)}/log?tailLines=${linhas}&limitBytes=${LIMITES.maxBytesLog}${cont}`;
        const r = await kube.get(path, { timeoutMs: LIMITES.timeoutMs, maxBytes: LIMITES.maxBytesLog + 4096 });
        if (r.status !== 200) return nega(r.status === 404 ? 404 : 502, `o cluster respondeu ${r.status}`);
        audit.registrar("leitura", { verbo: "get", alvo, linhas });
        return { id, ok: true, status: 200, dados: { texto: mascarar(r.body) } };
      }
      const r = await kube.get(caminho(ped.tipo, ped.namespace, ped.nome), { timeoutMs: LIMITES.timeoutMs, maxBytes: LIMITES.maxBytesObjeto });
      if (r.truncated) return nega(413, "recurso grande demais para enviar");
      if (r.status !== 200) return nega(r.status === 404 ? 404 : 502, `o cluster respondeu ${r.status}`);
      audit.registrar("leitura", { verbo: "get", alvo });
      return { id, ok: true, status: 200, dados: mascararObjeto(JSON.parse(r.body)) };
    } catch (e) {
      return nega(502, e instanceof Error ? e.message.slice(0, 150) : "falha ao falar com o cluster");
    }
  };
}
