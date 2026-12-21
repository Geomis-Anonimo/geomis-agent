import type { Audit } from "./audit.js";
import type { KubeApi } from "./kube.js";
import { aplicar, ErroEscrita, preparar, type Aplicado } from "./escrita.js";
import { caminho } from "./leitura.js";
import { listarTipo } from "./leitura.js";
import { mascarar, mascararConfigMap, mascararObjeto, sanitizarSecret } from "./mask.js";
import { nomeValido, recusa, type Pedido, type Politica } from "./policy.js";

export interface Resposta {
  id: string;
  ok: boolean;
  status: number;
  dados?: unknown;
  erro?: string;
  motivo?: "recusado";
  /** Resposta de uma aplicação: é entregue mesmo que a janela feche no meio (o patch já foi). */
  aplicacao?: boolean;
}

export interface Escrita {
  /** Chave do HMAC do hash da proposta (o token da Ponte). */
  chave: string;
  /** Depois de um patch aplicado num Deployment: acompanhar o rollout. */
  aoAplicar?: (a: Aplicado) => void;
}

export const LIMITES = { porMinuto: 150, maxBytesObjeto: 1_500_000, maxBytesLog: 262_144, linhasMax: 1000, linhasPadrao: 200, timeoutMs: 15_000, maxBytesValor: 65_536 };

/** Valor de UMA chave de Secret: texto UTF-8 ou, se for binário ou grande demais, só o tamanho. Nunca vai para a auditoria. */
function valorDe(bytes: Buffer): { valor?: string; binario: boolean; bytes: number } {
  if (bytes.length > LIMITES.maxBytesValor) return { binario: true, bytes: bytes.length };
  try {
    return { valor: new TextDecoder("utf-8", { fatal: true }).decode(bytes), binario: false, bytes: bytes.length };
  } catch {
    return { binario: true, bytes: bytes.length };
  }
}

/**
 * Atende um pedido de leitura do Geomis. Ordem: verbo → tipo → namespace → nome → taxa → cluster → tamanho → máscara.
 * Tudo que for recusado é registrado na auditoria local e devolvido com motivo "recusado".
 */
export function criarHandler(kube: KubeApi, audit: Audit, politica: () => Politica, agora: () => number = Date.now, dentroDaJanela: () => boolean = () => true, escrita?: Escrita) {
  const recentes: number[] = [];

  return async function tratar(ped: Pedido): Promise<Resposta> {
    const id = String(ped?.id ?? "");
    const alvo = `${ped?.tipo ?? "?"} ${ped?.namespace ?? ""}/${ped?.nome ?? ""}`.slice(0, 200);
    const nega = (status: number, erro: string, motivo?: "recusado"): Resposta => {
      audit.registrar(motivo ? "recusado" : "erro", { verbo: String(ped?.verbo ?? "?").slice(0, 20), alvo, motivo: erro.slice(0, 200) });
      return { id, ok: false, status, erro, motivo };
    };
    if (!id || typeof ped !== "object") return nega(400, "pedido inválido", "recusado");

    // defesa extra: fora da janela a Ponte não lê nada, mesmo que o Geomis pedisse
    if (!dentroDaJanela()) return nega(403, "fora da janela de conexão", "recusado");

    const motivo = recusa(politica(), ped);
    if (motivo) return nega(403, motivo, "recusado");
    if (ped.verbo === "watch") return nega(403, "watch é feito pela própria Ponte, não por pedido", "recusado");

    const t = agora();
    while (recentes.length && t - recentes[0] > 60_000) recentes.shift();
    if (recentes.length >= LIMITES.porMinuto) return nega(429, "limite de leituras por minuto da Ponte", "recusado");
    recentes.push(t);

    if (ped.tipo === "escrita") {
      // READ_ONLY=true: não existe método de escrita no cliente do cluster, e nada é nem simulado
      if (!kube.patch || !escrita) return nega(403, "a Ponte está em modo somente leitura (READ_ONLY=true)", "recusado");
      const aplicacao = ped.verbo === "aplicar";
      // só o que foi pedido (ação e alvo) é auditado, nunca valores
      const registro = { acao: String(ped.params?.acao).slice(0, 20), alvo: `${ped.namespace}/${ped.nome}`.slice(0, 300) };
      try {
        const ctx = { kube, politica: politica(), chave: escrita.chave };
        if (!aplicacao) {
          const dados = await preparar(ctx, ped);
          audit.registrar("proposta_preparada", { ...registro, hash: dados.hash });
          return { id, ok: true, status: 200, dados };
        }
        audit.registrar("aprovacao_recebida", { ...registro, proposta: Number(ped.params?.proposta), hash: String(ped.params?.hash).slice(0, 64) });
        const feito = await aplicar(ctx, ped);
        audit.registrar("aplicado", { ...registro, hash: feito.hash });
        escrita.aoAplicar?.(feito);
        return { id, ok: true, status: 200, dados: { aplicado: true, rollout: feito.acompanhar }, aplicacao };
      } catch (e) {
        const erro = e instanceof ErroEscrita ? e : new ErroEscrita(502, "falha ao falar com o cluster");
        audit.registrar(erro.recusado ? "recusado" : "erro", { ...registro, verbo: ped.verbo, motivo: erro.message.slice(0, 200) });
        return { id, ok: false, status: erro.status, erro: erro.message.slice(0, 300), motivo: erro.recusado ? "recusado" : undefined, aplicacao };
      }
    }

    try {
      if (ped.tipo === "secrets/valor") {
        const chave = String(ped.params?.chave);
        const r = await kube.get(caminho("secrets", ped.namespace, ped.nome), { timeoutMs: LIMITES.timeoutMs, maxBytes: LIMITES.maxBytesObjeto });
        if (r.truncated) return nega(413, "recurso grande demais para enviar");
        if (r.status !== 200) return nega(r.status === 404 ? 404 : 502, `o cluster respondeu ${r.status}`);
        const v = (JSON.parse(r.body).data ?? {})[chave];
        if (typeof v !== "string") return nega(404, "chave não encontrada");
        // só o fato é auditado (qual Secret e qual chave), nunca o valor
        audit.registrar("revelacao", { alvo: `${ped.namespace}/${ped.nome}#${chave}`.slice(0, 300) });
        return { id, ok: true, status: 200, dados: valorDe(Buffer.from(v, "base64")) };
      }
      if (ped.tipo === "env/valor") {
        const recurso = String(ped.params?.recurso);
        const r = await kube.get(caminho(recurso, ped.namespace, ped.nome), { timeoutMs: LIMITES.timeoutMs, maxBytes: LIMITES.maxBytesObjeto });
        if (r.truncated) return nega(413, "recurso grande demais para enviar");
        if (r.status !== 200) return nega(r.status === 404 ? 404 : 502, `o cluster respondeu ${r.status}`);
        const doc = JSON.parse(r.body);
        const spec = recurso === "pods" ? doc.spec : doc.spec?.template?.spec;
        const cont = [...(spec?.initContainers ?? []), ...(spec?.containers ?? [])].find((c: any) => c?.name === ped.params?.container);
        const env = (cont?.env ?? []).find((e: any) => e?.name === ped.params?.env);
        if (!env || typeof env.value !== "string") return nega(404, "variável não encontrada ou sem valor direto");
        audit.registrar("revelacao", { alvo: `${recurso}:${ped.namespace}/${ped.nome}/${String(ped.params?.container)}#${String(ped.params?.env)}`.slice(0, 300) });
        return { id, ok: true, status: 200, dados: valorDe(Buffer.from(env.value, "utf8")) };
      }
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
      const obj = JSON.parse(r.body);
      // Secret nunca sai com valor; ConfigMap sai com a máscara de segredos nas chaves e nos valores
      const dados = ped.tipo === "secrets" ? sanitizarSecret(obj) : ped.tipo === "configmaps" ? mascararConfigMap(obj) : mascararObjeto(obj);
      return { id, ok: true, status: 200, dados };
    } catch (e) {
      // em pedidos que tocam Secrets a mensagem do erro não é repassada (um erro de JSON pode citar um pedaço do conteúdo)
      const sensivel = ped.tipo === "secrets" || ped.tipo === "secrets/valor" || ped.tipo === "env/valor";
      return nega(502, sensivel ? "falha ao ler o recurso" : e instanceof Error ? e.message.slice(0, 150) : "falha ao falar com o cluster");
    }
  };
}
