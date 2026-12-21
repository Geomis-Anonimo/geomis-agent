import type { Audit } from "./audit.js";
import type { KubeApi } from "./kube.js";
import { caminho } from "./leitura.js";
import { listarTipo } from "./leitura.js";
import { mascarar, mascararObjeto } from "./mask.js";
import { nomeValido, recusa, type Pedido, type Politica } from "./policy.js";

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
        return { id, ok: true, status: 200, dados: { itens: itens.slice(0, 5000) } };
      }
      if (ped.tipo === "pods/log") {
        const linhas = Math.max(1, Math.min(Number(ped.params?.linhas ?? LIMITES.linhasPadrao) || LIMITES.linhasPadrao, LIMITES.linhasMax));
        const anterior = ped.params?.previous === true ? "&previous=true" : "";
        const pedido = (c: string) => `${caminho("pods", ped.namespace, ped.nome)}/log?tailLines=${linhas}&limitBytes=${LIMITES.maxBytesLog}${anterior}${c ? `&container=${encodeURIComponent(c)}` : ""}`;
        const opts = { timeoutMs: LIMITES.timeoutMs, maxBytes: LIMITES.maxBytesLog + 4096 };
        let cont = typeof ped.params?.container === "string" && nomeValido(ped.params.container) ? ped.params.container : "";
        let r = await kube.get(pedido(cont), opts);
        if (r.status === 400 && !cont) {
          // pod com mais de um container: o cluster exige o nome. Usa o padrão do pod (ou o primeiro).
          const pr = await kube.get(caminho("pods", ped.namespace, ped.nome), { timeoutMs: LIMITES.timeoutMs, maxBytes: LIMITES.maxBytesObjeto });
          if (pr.status === 200 && !pr.truncated) {
            const pod = JSON.parse(pr.body);
            const padrao = pod.metadata?.annotations?.["kubectl.kubernetes.io/default-container"];
            const nomes: string[] = [...(pod.spec?.containers ?? []), ...(pod.spec?.initContainers ?? [])].map((c: any) => String(c?.name ?? ""));
            cont = nomes.includes(padrao) ? padrao : nomes.find(nomeValido) ?? "";
            if (cont) r = await kube.get(pedido(cont), opts);
          }
        }
        if (r.status === 400) return nega(400, "o cluster não entregou o log (container ainda não iniciou ou sem log anterior); escolha o container");
        if (r.status !== 200) return nega(r.status === 404 ? 404 : 502, `o cluster respondeu ${r.status}`);
        audit.registrar("leitura", { verbo: "get", alvo, linhas });
        return { id, ok: true, status: 200, dados: { texto: mascarar(r.body), container: cont } };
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
