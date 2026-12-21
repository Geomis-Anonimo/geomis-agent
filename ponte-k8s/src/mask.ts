/** Máscara de segredos nos logs e nos objetos devolvidos ao Geomis (mesmos padrões do backend: MascaraSegredos.java). */
export const MASCARA = "***";

const PEM = /-----BEGIN [A-Z ]*PRIVATE KEY-----[\s\S]*?(?:-----END [A-Z ]*PRIVATE KEY-----|$)/g;
const AUTH = /(authorization\s*[:=]\s*)(?:bearer\s+|basic\s+|token\s+)?[^\s"',;]+/gi;
const BEARER = /(bearer\s+)[A-Za-z0-9._~+/=-]{8,}/gi;
const CHAVE_VALOR =
  /((?:[\w.-]*?(?:token|passw(?:or)?d|passwd|pwd|secret|api[_-]?key|apikey|access[_-]?key|private[_-]?key|credential)[\w.-]*)"?\s*[:=]\s*"?)([^\s"',;&}]+)/gi;
const URL_SENHA = /([a-z][a-z0-9+.-]*:\/\/[^\s:/@]+:)([^\s@/]+)(@)/gi;
const CONHECIDOS =
  /\b(?:ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|sk-[A-Za-z0-9_-]{20,}|AKIA[0-9A-Z]{16}|xox[baprs]-[A-Za-z0-9-]{10,}|eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{5,})\b/g;
const NOME_SENSIVEL = /token|passw|pwd|secret|api[_-]?key|apikey|access[_-]?key|private[_-]?key|credential|authorization/i;

export function mascarar(texto: string): string {
  if (!texto) return "";
  return texto
    .replace(PEM, "-----CHAVE PRIVADA OCULTA-----")
    .replace(AUTH, `$1${MASCARA}`)
    .replace(BEARER, `$1${MASCARA}`)
    .replace(URL_SENHA, `$1${MASCARA}$3`)
    .replace(CHAVE_VALOR, `$1${MASCARA}`)
    .replace(CONHECIDOS, MASCARA);
}

/** Objeto de recurso: valores de env e campos de nome sensível viram "***"; a anotação last-applied-configuration some. */
export function mascararObjeto(o: unknown): unknown {
  if (Array.isArray(o)) return o.map(mascararObjeto);
  if (o && typeof o === "object") {
    const m = o as Record<string, unknown>;
    const varSensivel = typeof m.name === "string" && NOME_SENSIVEL.test(m.name);
    const out: Record<string, unknown> = {};
    for (const [k, v] of Object.entries(m)) {
      if (k === "kubectl.kubernetes.io/last-applied-configuration" || k === "managedFields") continue;
      if (typeof v === "string" && (NOME_SENSIVEL.test(k) || (varSensivel && k === "value"))) out[k] = MASCARA;
      else out[k] = mascararObjeto(v);
    }
    return out;
  }
  return o;
}
