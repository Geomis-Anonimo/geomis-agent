/** JSON → YAML simples, só para mostrar um recurso (aba YAML, somente leitura). Não interpreta nada: só formata texto. */
const SIMPLES = /^[A-Za-z_][A-Za-z0-9_./-]*$/;

function escalar(v: unknown, recuo: string): string {
  if (v === null || v === undefined) return "null";
  if (typeof v === "number" || typeof v === "boolean") return String(v);
  const s = String(v);
  if (s.includes("\n")) return "|-\n" + s.split("\n").map((l) => recuo + "  " + l).join("\n");
  if (s === "" || !SIMPLES.test(s) || /^(true|false|null|yes|no|on|off|~)$/i.test(s) || /^[\d.+-]/.test(s)) return JSON.stringify(s);
  return s;
}

export function toYaml(o: unknown, recuo = ""): string {
  if (Array.isArray(o)) {
    if (o.length === 0) return "[]";
    return o
      .map((v) => {
        if (v && typeof v === "object") {
          const corpo = toYaml(v, recuo + "  ");
          return corpo === "{}" || corpo === "[]" ? `${recuo}- ${corpo}` : `${recuo}- ${corpo.slice((recuo + "  ").length)}`;
        }
        return `${recuo}- ${escalar(v, recuo)}`;
      })
      .join("\n");
  }
  if (o && typeof o === "object") {
    const e = Object.entries(o as Record<string, unknown>);
    if (e.length === 0) return "{}";
    return e
      .map(([k, v]) => {
        const chave = SIMPLES.test(k) ? k : JSON.stringify(k);
        if (v && typeof v === "object") {
          const corpo = toYaml(v, recuo + "  ");
          return corpo === "{}" || corpo === "[]" ? `${recuo}${chave}: ${corpo}` : `${recuo}${chave}:\n${corpo}`;
        }
        return `${recuo}${chave}: ${escalar(v, recuo)}`;
      })
      .join("\n");
  }
  return escalar(o, recuo);
}
