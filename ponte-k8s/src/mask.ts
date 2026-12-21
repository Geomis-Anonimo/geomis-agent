/** Máscara de segredos nos logs e nos objetos devolvidos ao Geomis (mesmos padrões do backend: MascaraSegredos.java). */
export const MASCARA = "***";

const PEM = /-----BEGIN [A-Z ]*PRIVATE KEY-----[\s\S]*?(?:-----END [A-Z ]*PRIVATE KEY-----|$)/g;
const AUTH = /(authorization\s*[:=]\s*)(?:bearer\s+|basic\s+|token\s+)?[^\s"',;]+/gi;
const BEARER = /(bearer\s+)[A-Za-z0-9._~+/=-]{8,}/gi;
const CHAVE_VALOR =
  /((?:[\w.-]*?(?:token|passw(?:or)?d|passwd|pwd|secret|api[_-]?key|apikey|access[_-]?key|private[_-]?key|credential|connection[_-]?string|conn[_-]?str)[\w.-]*)"?\s*[:=]\s*"?)([^\s"',;&}]+)/gi;
const URL_SENHA = /([a-z][a-z0-9+.-]*:\/\/[^\s:/@]+:)([^\s@/]+)(@)/gi;
const CONHECIDOS =
  /\b(?:ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|sk-[A-Za-z0-9_-]{20,}|AKIA[0-9A-Z]{16}|xox[baprs]-[A-Za-z0-9-]{10,}|eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{5,})\b/g;
const NOME_SENSIVEL = /token|passw|pwd|secret|api[_-]?key|apikey|access[_-]?key|private[_-]?key|credential|authorization|connection[_-]?string|conn[_-]?str/i;
export const OCULTO = "••••";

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
      // variável de ambiente com valor direto que parece segredo (URL com senha, token conhecido, chave privada...)
      else if (typeof v === "string" && k === "value" && typeof m.name === "string" && mascarar(v) !== v) out[k] = MASCARA;
      else out[k] = mascararObjeto(v);
    }
    return out;
  }
  return o;
}

/** ConfigMap: mostra os valores, mas com a máscara de segredos nas chaves (nome sensível) e nos valores. Binário não é mostrado. */
export function mascararConfigMap(o: unknown): unknown {
  const m = mascararObjeto(o) as Record<string, unknown>;
  if (!m || typeof m !== "object") return m;
  const out: Record<string, unknown> = { ...m };
  if (m.data && typeof m.data === "object") {
    out.data = Object.fromEntries(Object.entries(m.data as Record<string, unknown>).map(([k, v]) => [k, typeof v === "string" ? mascarar(v) : v]));
  }
  if (m.binaryData && typeof m.binaryData === "object") {
    out.binaryData = Object.fromEntries(Object.keys(m.binaryData as object).map((k) => [k, "(binário oculto)"]));
  }
  return out;
}

/**
 * Secret: `data` e `stringData` NUNCA saem com valor. Cada chave vira "•••• (N B)": mantém o nome da chave e o tamanho em bytes.
 * É a única forma de um Secret inteiro sair da Ponte; o valor de uma chave só sai pelo pedido de revelação (secrets/valor).
 */
export function sanitizarSecret(o: unknown): unknown {
  if (!o || typeof o !== "object" || Array.isArray(o)) return o;
  const { data, stringData, ...resto } = o as Record<string, any>;
  const out = mascararObjeto(resto) as Record<string, unknown>;
  if (data && typeof data === "object") {
    out.data = Object.fromEntries(Object.entries(data).map(([k, v]) => [k, `${OCULTO} (${Buffer.from(String(v), "base64").length} B)`]));
  }
  if (stringData && typeof stringData === "object") {
    out.stringData = Object.fromEntries(Object.entries(stringData).map(([k, v]) => [k, `${OCULTO} (${Buffer.byteLength(String(v))} B)`]));
  }
  return out;
}
